import com.atlassian.sal.api.component.ComponentLocator
import com.atlassian.sal.api.rdbms.ConnectionCallback
import com.atlassian.sal.api.rdbms.TransactionalExecutor
import com.atlassian.sal.api.rdbms.TransactionalExecutorFactory
import com.onresolve.scriptrunner.runner.rest.common.CustomEndpointDelegate
import groovy.json.JsonSlurper
import groovy.transform.TypeChecked
import platform.fixture.http.RestFixture

import java.lang.reflect.InvocationHandler
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import java.sql.Connection
import java.sql.DatabaseMetaData
import java.sql.PreparedStatement
import java.sql.ResultSet
import java.sql.SQLException

@TypeChecked
final class ScriptedJdbc implements InvocationHandler {
    private final Deque<Step> pending = new ArrayDeque<Step>()
    private final List<String> unexpected = new ArrayList<String>()

    private static final class Step {
        final String method
        final List<?> arguments
        final Object result

        Step(String method, List<?> arguments, Object result) {
            this.method = method
            this.arguments = arguments
            this.result = result
        }
    }

    void expect(String method, List<?> arguments = Collections.emptyList(), Object result = null) {
        pending.addLast(new Step(method, arguments, result))
    }

    <T> T handle(Class<T> api) {
        return api.cast(Proxy.newProxyInstance(api.classLoader, [api] as Class[], this))
    }

    @Override
    Object invoke(Object ignored, Method method, Object[] args) throws SQLException {
        String name = method.declaringClass.simpleName + '.' + method.name
        List<?> supplied = args == null ? Collections.emptyList() : Arrays.asList(args)
        Step expected = pending.peekFirst()
        if (expected == null || expected.method != name || expected.arguments != supplied) {
            String detail = name + supplied + ' (expected ' + (expected == null ? 'nothing' : expected.method + expected.arguments) + ')'
            unexpected.add(detail)
            throw new AssertionError((Object) detail)
        }
        pending.removeFirst()
        if (expected.result instanceof SQLException) throw (SQLException) expected.result
        return expected.result
    }

    void assertSettled() {
        assert unexpected.isEmpty(): unexpected
        assert pending.isEmpty(): pending.peekFirst().method
    }

    private void catalog(String table, List<String> columns) {
        expect('DatabaseMetaData.getColumns', [null, null, table, null], handle(ResultSet))
        for (String column : columns) {
            expect('ResultSet.next', [], true)
            expect('ResultSet.getString', ['COLUMN_NAME'], column)
        }
        expect('ResultSet.next', [], false)
        expect('ResultSet.close')
    }

    private void readCatalog() {
        expect('Connection.getMetaData', [], handle(DatabaseMetaData))
        catalog('content', ['contentid', 'contenttype', 'title', 'creator', 'creationdate', 'lastmodifier',
            'lastmoddate', 'prevver', 'content_status', 'spaceid', 'version'])
        expect('Connection.getMetaData', [], handle(DatabaseMetaData))
        catalog('spaces', ['spaceid', 'spacekey', 'spacename', 'spacetype', 'spacestatus', 'creator', 'creationdate', 'homepage'])
        expect('Connection.getMetaData', [], handle(DatabaseMetaData))
        catalog('user_mapping', ['user_key', 'username', 'lower_username'])
        expect('Connection.getMetaData', [], handle(DatabaseMetaData))
        catalog('cwd_user', ['id', 'user_name', 'lower_user_name', 'display_name', 'directory_id'])
    }

    private void readQuery(String sql, List<String> bindings, List<? extends Map<String, String>> rows,
                           String failure = null, boolean moreRows = false) {
        expect('Connection.prepareStatement', [sql], handle(PreparedStatement))
        bindings.eachWithIndex { String value, int index -> expect('PreparedStatement.setString', [index + 1, value]) }
        if (failure != null) {
            expect('PreparedStatement.executeQuery', [], new SQLException(failure))
        } else {
            expect('PreparedStatement.executeQuery', [], handle(ResultSet))
            for (Map<String, String> row : rows) {
                expect('ResultSet.next', [], true)
                row.each { String column, String value -> expect('ResultSet.getString', [column], value) }
            }
            // An extra row tells the endpoint the result was truncated without reading its cells.
            expect('ResultSet.next', [], moreRows)
            expect('ResultSet.close')
        }
        expect('Statement.close')
    }

    Connection picker(boolean broken, boolean noAggregateRow = false) {
        readCatalog()
        List<Map<String, String>> rows = new ArrayList<Map<String, String>>()
        if (!noAggregateRow) rows.add([spaces: '7'])
        readQuery('SELECT COUNT(*) AS spaces FROM spaces s', [], rows, broken ? 'count unavailable' : null)
        expect('Connection.close')
        return handle(Connection)
    }

    Connection pickerWithoutUsableStatement() {
        readCatalog()
        expect('Connection.prepareStatement', ['SELECT COUNT(*) AS spaces FROM spaces s'],
            new SQLException('connection lost before preparing the count'))
        expect('Connection.close')
        return handle(Connection)
    }

    Connection incompatibleSchema(boolean missingTitle = false) {
        expect('Connection.getMetaData', [], handle(DatabaseMetaData))
        List<String> columns = ['contentid', 'contenttype', 'title', 'creator', 'creationdate', 'lastmodifier',
            'lastmoddate', 'content_status', 'spaceid', 'version']
        if (missingTitle) columns.remove('title')
        catalog('content', columns)
        expect('Connection.close')
        return handle(Connection)
    }

    Connection unavailableCatalogue() {
        expect('Connection.getMetaData', [], new SQLException('catalogue unavailable'))
        expect('Connection.close')
        return handle(Connection)
    }

    enum SpaceResult { MISSING, ONE_PAGE, MORE_PAGES, HALF_CAP, MAXIMUM_CAP, EMPTY, PAGE_READ_FAILED, HEADER_FAILED, COUNT_FAILED, NO_AGGREGATE_ROW }

    Connection space(SpaceResult result) {
        readCatalog()
        String creatorDisplay = '(SELECT MAX(dc.display_name) FROM cwd_user dc WHERE dc.lower_user_name = LOWER(uc.username)) AS creatordisplay'
        String modifierDisplay = '(SELECT MAX(dm.display_name) FROM cwd_user dm WHERE dm.lower_user_name = LOWER(um.username)) AS modifierdisplay'
        String header = 'SELECT s.spacekey, s.spacename, s.spacetype, s.spacestatus, s.creator, s.creationdate, ' +
            'uc.username AS creatorname, ' + creatorDisplay + ' FROM spaces s ' +
            'LEFT JOIN user_mapping uc ON uc.user_key = s.creator WHERE s.spacekey = ?'
        Map<String, String> spaceRow = [spacekey: 'DOC', spacename: 'Docs & Ops', spacetype: 'global', spacestatus: 'CURRENT',
            creator: 'u1', creationdate: '2026-01-02', creatorname: 'editor', creatordisplay: 'Editor']
        List<Map<String, String>> headerRows = new ArrayList<Map<String, String>>()
        if (result != SpaceResult.MISSING) headerRows.add(spaceRow)
        readQuery(header, ['DOC'], headerRows, result == SpaceResult.HEADER_FAILED ? 'space row unavailable' : null)
        if (result != SpaceResult.MISSING && result != SpaceResult.HEADER_FAILED) {
            String counts = 'SELECT COUNT(CASE WHEN c.content_status = ? THEN 1 END) AS livepages, ' +
                'COUNT(CASE WHEN c.content_status = ? THEN 1 END) AS trashpages FROM content c ' +
                'JOIN spaces s ON s.spaceid = c.spaceid WHERE s.spacekey = ? AND c.contenttype = ? ' +
                'AND c.prevver IS NULL AND (c.content_status = ? OR c.content_status = ?)'
            String livePages = result == SpaceResult.EMPTY ? '0' : result == SpaceResult.MORE_PAGES ? '2' :
                result == SpaceResult.MAXIMUM_CAP ? '20001' : result == SpaceResult.HALF_CAP ? '10001' : '1'
            List<Map<String, String>> aggregate = new ArrayList<Map<String, String>>()
            if (result != SpaceResult.NO_AGGREGATE_ROW) aggregate.add([livepages: livePages, trashpages: '2'])
            readQuery(counts, ['current', 'deleted', 'DOC', 'PAGE', 'current', 'deleted'], aggregate,
                result == SpaceResult.COUNT_FAILED ? 'aggregate unavailable' : null)
            String pages = 'SELECT c.contentid, c.title, c.creator, c.creationdate, c.lastmodifier, c.lastmoddate, ' +
                'uc.username AS creatorname, um.username AS modifiername, ' + creatorDisplay + ', ' + modifierDisplay +
                ' FROM content c JOIN spaces s ON s.spaceid = c.spaceid ' +
                'LEFT JOIN user_mapping uc ON uc.user_key = c.creator LEFT JOIN user_mapping um ON um.user_key = c.lastmodifier ' +
                'WHERE s.spacekey = ? AND c.contenttype = ? AND c.content_status = ? AND c.prevver IS NULL ' +
                'ORDER BY c.lastmoddate DESC, c.contentid DESC'
            Map<String, String> pageRow = [contentid: '41', title: '=Status <Draft>', creator: 'u1', creationdate: '2026-01-02',
                lastmodifier: (String) null, lastmoddate: '2026-01-03', creatorname: 'editor', modifiername: (String) null,
                creatordisplay: 'Editor', modifierdisplay: (String) null]
            List<Map<String, String>> listed = new ArrayList<Map<String, String>>()
            if (result == SpaceResult.MAXIMUM_CAP || result == SpaceResult.HALF_CAP) {
                int returned = result == SpaceResult.MAXIMUM_CAP ? 20000 : 10000
                for (int position = 1; position <= returned; position++) {
                    Map<String, String> row = new LinkedHashMap<String, String>(pageRow)
                    row.put('contentid', Integer.toString(20002 - position))
                    row.put('title', 'Fixture page ' + Integer.toString(position) + ' / end')
                    listed.add(row)
                }
            } else if (result != SpaceResult.EMPTY) {
                listed.add(pageRow)
            }
            readQuery(pages, ['DOC', 'PAGE', 'current'], listed,
                result == SpaceResult.PAGE_READ_FAILED ? 'pages unavailable' : null,
                result in [SpaceResult.MORE_PAGES, SpaceResult.MAXIMUM_CAP, SpaceResult.HALF_CAP])
        }
        expect('Connection.close')
        return handle(Connection)
    }

    Connection find(boolean broken) {
        readCatalog()
        String sql = 'SELECT s.spacekey, s.spacename, s.spacestatus, ' +
            '(SELECT COUNT(*) FROM content c WHERE c.spaceid = s.spaceid ' +
            'AND c.contenttype = ? AND c.content_status = ? AND c.prevver IS NULL) AS pages ' +
            'FROM spaces s WHERE LOWER(s.spacekey) LIKE ? OR LOWER(s.spacename) LIKE ? ' +
            'ORDER BY CASE WHEN LOWER(s.spacekey) = ? THEN 0 WHEN LOWER(s.spacekey) LIKE ? THEN 1 ' +
            'WHEN LOWER(s.spacename) LIKE ? THEN 2 ELSE 3 END, LOWER(s.spacekey)'
        List<String> bindings = ['PAGE', 'current', '%dev%', '%dev%', 'dev', 'dev%', 'dev%']
        readQuery(sql, bindings, [[spacekey: 'DEV', spacename: 'Dev & Ops', spacestatus: 'CURRENT', pages: '8']],
            broken ? 'catalogued read failed' : null)
        expect('Connection.close')
        return handle(Connection)
    }
}

@TypeChecked
final class SchemeLocator extends ComponentLocator {
    Object factory
    final List<String> requests = new ArrayList<String>()

    @Override
    protected <T> T getComponentInternal(Class<T> type) {
        requests.add(type.name)
        return type.cast(factory)
    }
}

@TypeChecked
final class ReadOnlyExecutor implements TransactionalExecutor, TransactionalExecutorFactory {
    enum Result { CONNECT, NO_EXECUTOR, NO_RESULT }

    Connection connection
    Result result = Result.CONNECT
    int factories
    int callbacks

    @Override TransactionalExecutor createReadOnly() { factories++; return result == Result.NO_EXECUTOR ? null : this }

    @Override <A> A execute(ConnectionCallback<A> callback) {
        callbacks++
        if (result == Result.NO_RESULT) return null
        try {
            return callback.execute(connection)
        } finally {
            connection.close()
        }
    }
}

@TypeChecked
final class RouteProbe extends CustomEndpointDelegate {
    @Override Object run() { return null }

    void add(String verb, Closure<?> handler) {
        register('routeProbe', [httpMethod: verb], handler)
    }
}

@TypeChecked
static CustomEndpointDelegate loadScript(ClassLoader loader) {
    return CustomEndpointDelegate.cast(Class.forName('confluenceDCspaceInfo', true, loader).getDeclaredConstructor().newInstance())
}

@TypeChecked
static RestFixture loadProvider(String namespace, ClassLoader loader) {
    return RestFixture.cast(Class.forName('platform.fixture.http.' + namespace + '.Provider', true, loader).getDeclaredConstructor().newInstance())
}

@TypeChecked
static void requireMissing(String name, ClassLoader loader) {
    try {
        Class.forName(name, false, loader)
        throw new AssertionError((Object) ('Unexpected class on endpoint loader: ' + name))
    } catch (ClassNotFoundException expected) {
        assert expected.message.contains(name)
    }
}

@TypeChecked
static RestFixture.Reply sendRequest(CustomEndpointDelegate endpoint, RestFixture fixture,
                                     Map<String, String> parameters, SchemeLocator locator) {
    ComponentLocator.setComponentLocator(locator)
    AutoCloseable installed = fixture.install()
    try {
        Object reply = endpoint.route('spaceInfo', 'GET').dispatch(fixture.query(parameters), '', null)
        assert fixture.responseType().isInstance(reply)
        return fixture.snapshot(reply)
    } finally {
        installed.close()
        ComponentLocator.setComponentLocator(null)
    }
}

@TypeChecked
static Map<?, ?> json(RestFixture.Reply reply, int status) {
    assert reply.status() == status
    assert reply.type() == 'application/json; charset=UTF-8'
    assert reply.disposition() == null
    return (Map<?, ?>) new JsonSlurper().parseText((String) reply.entity())
}

@TypeChecked
static void checkRouteContracts() {
    RouteProbe router = new RouteProbe()
    router.add('GET') { Object params, String body -> body }
    router.add('POST') { Object params, String body, Object request -> request }
    assert router.route('routeProbe', 'GET').dispatch(null, 'body', 'request') == 'body'
    assert router.route('routeProbe', 'POST').dispatch(null, 'body', 'request') == 'request'
    try {
        router.add('GET') { Object a, String b -> b }
        assert false: 'accepted a duplicate route'
    } catch (IllegalArgumentException expected) {
        assert expected.message.contains('Duplicate route')
    }
    try {
        router.add('PUT') { String body -> body }
        assert false: 'accepted an invalid handler arity'
    } catch (IllegalArgumentException expected) {
        assert expected.message.contains('arity')
    }
    try {
        router.route('routeProbe', 'DELETE')
        assert false: 'resolved an unregistered route'
    } catch (IllegalArgumentException expected) {
        assert expected.message.contains('No route')
    }
}

@TypeChecked
static RestFixture.Reply readReport(CustomEndpointDelegate endpoint, RestFixture fixture, Map<String, String> query,
                                   ScriptedJdbc jdbc, Connection connection) {
    ReadOnlyExecutor executor = new ReadOnlyExecutor(connection: connection)
    SchemeLocator locator = new SchemeLocator(factory: executor)
    RestFixture.Reply reply = sendRequest(endpoint, fixture, query, locator)
    assert locator.requests == ['com.atlassian.sal.api.rdbms.TransactionalExecutorFactory']
    assert executor.factories == 1 && executor.callbacks == 1
    jdbc.assertSettled()
    return reply
}

@TypeChecked
static void pickerReadsOnlyTheCount(CustomEndpointDelegate endpoint, RestFixture fixture) {
    ScriptedJdbc counted = new ScriptedJdbc()
    Map<?, ?> summary = json(readReport(endpoint, fixture, [format: 'json'], counted, counted.picker(false)), 200)
    assert summary.get('spaces') == '7'
    assert !summary.containsKey('hits')

    ScriptedJdbc emptyAggregate = new ScriptedJdbc()
    Map<?, ?> unmeasured = json(readReport(endpoint, fixture, [format: 'json'], emptyAggregate,
        emptyAggregate.picker(false, true)), 200)
    assert unmeasured.containsKey('spaces') && unmeasured.get('spaces') == null

    ScriptedJdbc readable = new ScriptedJdbc()
    RestFixture.Reply html = readReport(endpoint, fixture, [:], readable, readable.picker(false))
    assert html.status() == 200 && html.type() == 'text/html; charset=UTF-8'
    assert html.entity().toString().contains('7 spaces on this instance.')

    ScriptedJdbc failed = new ScriptedJdbc()
    RestFixture.Reply picker = readReport(endpoint, fixture, [:], failed, failed.picker(true))
    assert picker.status() == 200
    assert picker.type() == 'text/html; charset=UTF-8'
    String page = (String) picker.entity()
    assert page.contains('The number of spaces could not be read')
    assert page.contains('id="q"')
    assert !page.contains('0 spaces on this instance')

    ScriptedJdbc disconnected = new ScriptedJdbc()
    RestFixture.Reply noCount = readReport(endpoint, fixture, [format: '   '], disconnected,
        disconnected.pickerWithoutUsableStatement())
    assert noCount.status() == 200 && noCount.type() == 'text/html; charset=UTF-8'
    assert noCount.entity().toString().contains('The number of spaces could not be read')
    assert noCount.entity().toString().contains('id="q"')
    assert !noCount.entity().toString().contains('0 spaces on this instance')

    ScriptedJdbc noExport = new ScriptedJdbc()
    Map<?, ?> refusal = json(readReport(endpoint, fixture, [format: 'csv'], noExport, noExport.picker(false)), 400)
    assert refusal.get('stage') == 'request'
    assert refusal.get('error').toString().contains('A CSV is produced for one space.')
}

@TypeChecked
static void spaceReportDistinguishesMissingAndPartial(CustomEndpointDelegate endpoint, RestFixture fixture) {
    ScriptedJdbc absent = new ScriptedJdbc()
    Map<?, ?> missing = json(readReport(endpoint, fixture, [space: 'DOC', format: 'json'], absent,
        absent.space(ScriptedJdbc.SpaceResult.MISSING)), 404)
    assert missing.get('stage') == 'The space'
    assert missing.get('error').toString().contains('The statement ran and matched nothing.')

    ScriptedJdbc complete = new ScriptedJdbc()
    Map<?, ?> report = json(readReport(endpoint, fixture, [space: 'DOC', format: 'json', limit: 'invalid'],
        complete, complete.space(ScriptedJdbc.SpaceResult.ONE_PAGE)), 200)
    assert ((Map<?, ?>) report.get('space')).get('name') == 'Docs & Ops'
    assert report.get('counts') == [readable: true, currentPages: '1', trashPages: '2']
    Map<?, ?> pages = (Map<?, ?>) report.get('pages')
    assert pages.get('cap') == 5000
    assert pages.get('truncated') == false
    assert ((List<Map<?, ?>>) pages.get('items')).first().get('title') == '=Status <Draft>'

    ScriptedJdbc failed = new ScriptedJdbc()
    Map<?, ?> partial = json(readReport(endpoint, fixture, [space: 'DOC', format: 'json'], failed,
        failed.space(ScriptedJdbc.SpaceResult.PAGE_READ_FAILED)), 200)
    assert partial.get('counts') == report.get('counts')
    Map<?, ?> notReadable = (Map<?, ?>) partial.get('pages')
    assert notReadable.get('readable') == false
    assert notReadable.get('error').toString().contains('pages unavailable')
    assert !notReadable.containsKey('items')

    ScriptedJdbc htmlFixture = new ScriptedJdbc()
    RestFixture.Reply html = readReport(endpoint, fixture, [space: 'DOC'], htmlFixture,
        htmlFixture.space(ScriptedJdbc.SpaceResult.ONE_PAGE))
    assert html.status() == 200
    assert html.type() == 'text/html; charset=UTF-8'
    assert ((String) html.entity()).contains('Docs &amp; Ops (DOC)')
    assert ((String) html.entity()).contains('=Status &lt;Draft&gt;')
}

@TypeChecked
static void csvRequiresReadablePages(CustomEndpointDelegate endpoint, RestFixture fixture) {
    Map<String, String> query = [space: 'DOC', format: 'csv']
    ScriptedJdbc failed = new ScriptedJdbc()
    Map<?, ?> refusal = json(readReport(endpoint, fixture, query, failed, failed.space(ScriptedJdbc.SpaceResult.PAGE_READ_FAILED)), 500)
    assert refusal.get('stage') == 'The page list'
    assert refusal.get('error').toString().contains('No CSV is produced')

    ScriptedJdbc complete = new ScriptedJdbc()
    RestFixture.Reply csv = readReport(endpoint, fixture, query, complete, complete.space(ScriptedJdbc.SpaceResult.ONE_PAGE))
    assert csv.status() == 200
    assert csv.type() == 'text/csv; charset=UTF-8'
    assert csv.disposition() == 'attachment; filename="space-pages-DOC.csv"'
    List<String> rows = ((String) csv.entity()).readLines()
    assert rows.size() == 2
    assert rows.last().startsWith("DOC;'=Status <Draft>;41;")
    assert rows.last().endsWith(';complete;;')
}

@TypeChecked
static void pageLimitDistinguishesExactFitAndTruncation(CustomEndpointDelegate endpoint, RestFixture fixture) {
    Map<String, String> query = [space: 'DOC', limit: '1', format: 'json']
    for (boolean more : [false, true]) {
        ScriptedJdbc data = new ScriptedJdbc()
        ScriptedJdbc.SpaceResult outcome = more ? ScriptedJdbc.SpaceResult.MORE_PAGES : ScriptedJdbc.SpaceResult.ONE_PAGE
        Map<?, ?> report = json(readReport(endpoint, fixture, query, data, data.space(outcome)), 200)
        Map<?, ?> pages = (Map<?, ?>) report.get('pages')
        assert pages.get('cap') == 1 && pages.get('truncated') == more
        assert ((List<?>) pages.get('items')).size() == 1
    }
    ScriptedJdbc data = new ScriptedJdbc()
    RestFixture.Reply html = readReport(endpoint, fixture, [space: 'DOC', limit: '1'], data,
        data.space(ScriptedJdbc.SpaceResult.MORE_PAGES))
    assert html.status() == 200 && html.type() == 'text/html; charset=UTF-8'
    String entity = (String) html.entity()
    assert entity.contains('This list is shortened.')
    assert entity.contains('href="?space=DOC&amp;limit=2"')
}

@TypeChecked
static void emptyPagesAndFailedPagesAreNotInterchangeable(CustomEndpointDelegate endpoint, RestFixture fixture) {
    ScriptedJdbc empty = new ScriptedJdbc()
    RestFixture.Reply none = readReport(endpoint, fixture, [space: 'DOC'], empty, empty.space(ScriptedJdbc.SpaceResult.EMPTY))
    assert none.status() == 200
    assert none.entity().toString().contains('No current page is stored for this space.')
    assert !none.entity().toString().contains('That is a failed read, not a space without pages.')
    ScriptedJdbc failed = new ScriptedJdbc()
    RestFixture.Reply failure = readReport(endpoint, fixture, [space: 'DOC'], failed,
        failed.space(ScriptedJdbc.SpaceResult.PAGE_READ_FAILED))
    assert failure.status() == 200
    assert failure.entity().toString().contains('That is a failed read, not a space without pages.')
    assert !failure.entity().toString().contains('No current page is stored for this space.')
}

@TypeChecked
static void oversizedLimitStopsAtTheDocumentedMaximum(CustomEndpointDelegate endpoint, RestFixture fixture) {
    ScriptedJdbc estate = new ScriptedJdbc()
    RestFixture.Reply html = readReport(endpoint, fixture, [space: 'DOC', limit: '20001'], estate,
        estate.space(ScriptedJdbc.SpaceResult.MAXIMUM_CAP))
    assert html.status() == 200 && html.type() == 'text/html; charset=UTF-8'
    String entity = (String) html.entity()
    assert entity.contains('This is already the highest limit this endpoint accepts (20000).')
    assert entity.contains('Fixture page 1 / end') && entity.contains('Fixture page 20000 / end')
    assert !entity.contains('Fixture page 20001 / end')

    ScriptedJdbc half = new ScriptedJdbc()
    RestFixture.Reply expanded = readReport(endpoint, fixture, [space: 'DOC', limit: '10000'], half,
        half.space(ScriptedJdbc.SpaceResult.HALF_CAP))
    assert expanded.status() == 200 && expanded.type() == 'text/html; charset=UTF-8'
    assert expanded.entity().toString().count('href="?space=DOC&amp;limit=20000"') == 1
    assert expanded.entity().toString().contains('Fixture page 10000 / end')
    assert !expanded.entity().toString().contains('Fixture page 10001 / end')
}

@TypeChecked
static void schemaHeaderAndAggregateFailuresStayDistinct(CustomEndpointDelegate endpoint, RestFixture fixture) {
    Map<String, String> query = [space: 'DOC', format: 'json']
    ScriptedJdbc schema = new ScriptedJdbc()
    Map<?, ?> incompatible = json(readReport(endpoint, fixture, query, schema, schema.incompatibleSchema()), 500)
    assert incompatible.get('stage') == 'The database schema'
    assert incompatible.get('error').toString().contains('does not carry the column prevver')

    ScriptedJdbc multiple = new ScriptedJdbc()
    Map<?, ?> missingColumns = json(readReport(endpoint, fixture, query, multiple, multiple.incompatibleSchema(true)), 500)
    assert missingColumns.get('stage') == 'The database schema'
    assert missingColumns.get('error').toString().contains('does not carry the columns title, prevver')

    ScriptedJdbc header = new ScriptedJdbc()
    Map<?, ?> unknown = json(readReport(endpoint, fixture, query, header, header.space(ScriptedJdbc.SpaceResult.HEADER_FAILED)), 500)
    assert unknown.get('stage') == 'The space row'
    assert unknown.get('error').toString().contains('Whether this space exists is UNKNOWN')

    ScriptedJdbc count = new ScriptedJdbc()
    Map<?, ?> partial = json(readReport(endpoint, fixture, query, count, count.space(ScriptedJdbc.SpaceResult.COUNT_FAILED)), 200)
    Map<?, ?> counts = (Map<?, ?>) partial.get('counts')
    assert counts.get('readable') == false && counts.get('error').toString().contains('aggregate unavailable')
    assert !counts.containsKey('currentPages') && ((Map<?, ?>) partial.get('pages')).get('readable') == true

    ScriptedJdbc noAggregate = new ScriptedJdbc()
    Map<?, ?> withoutCount = json(readReport(endpoint, fixture, query, noAggregate,
        noAggregate.space(ScriptedJdbc.SpaceResult.NO_AGGREGATE_ROW)), 200)
    assert withoutCount.get('counts') == [readable: false,
        error: 'The aggregate returned no row, which an aggregate cannot do. Nothing is claimed.']
    assert ((Map<?, ?>) withoutCount.get('pages')).get('readable') == true

    ScriptedJdbc htmlCount = new ScriptedJdbc()
    RestFixture.Reply html = readReport(endpoint, fixture, [space: 'DOC'], htmlCount, htmlCount.space(ScriptedJdbc.SpaceResult.COUNT_FAILED))
    assert html.status() == 200 && html.type() == 'text/html; charset=UTF-8'
    assert html.entity().toString().contains('The page counts') && html.entity().toString().contains('aggregate unavailable')
    assert html.entity().toString().contains('=Status &lt;Draft&gt;')

    ScriptedJdbc catalogue = new ScriptedJdbc()
    RestFixture.Reply unavailable = readReport(endpoint, fixture, [space: 'DOC'], catalogue, catalogue.unavailableCatalogue())
    assert unavailable.status() == 500 && unavailable.type() == 'text/html; charset=UTF-8'
    assert unavailable.entity().toString().contains('The database schema')
    assert unavailable.entity().toString().contains('The database catalogue could not be read')
    assert unavailable.entity().toString().contains('The columns could not be verified, so nothing was read.')
}

@TypeChecked
static void absentExecutorAndAbsentResultAreReadFailures(CustomEndpointDelegate endpoint, RestFixture fixture) {
    for (ReadOnlyExecutor.Result result : [ReadOnlyExecutor.Result.NO_EXECUTOR, ReadOnlyExecutor.Result.NO_RESULT]) {
        ReadOnlyExecutor factory = new ReadOnlyExecutor(result: result)
        SchemeLocator locator = new SchemeLocator(factory: factory)
        Map<?, ?> refusal = json(sendRequest(endpoint, fixture, [format: 'json'], locator), 500)
        assert refusal.get('ok') == false && !refusal.containsKey('spaces')
        String error = refusal.get('error').toString()
        assert error.contains('That is a failed read, not an empty instance.')
        assert factory.factories == 1
        if (result == ReadOnlyExecutor.Result.NO_EXECUTOR) {
            assert factory.callbacks == 0 && refusal.get('stage') == 'The read-only connection'
            assert error.contains('createReadOnly() returned no executor')
        } else {
            assert factory.callbacks == 1 && refusal.get('stage') == 'The read-only executor'
            assert error.contains('The executor returned no result at all')
        }
    }
}

@TypeChecked
void runProfile(String profile) {
    CustomEndpointDelegate endpoint = loadScript(getClass().classLoader)
    ClassLoader loader = endpoint.getClass().classLoader
    endpoint.run()
    checkRouteContracts()
    assert endpoint.routeKeys() == ['spaceInfo GET'] as Set<String>
    assert endpoint.route('spaceInfo', 'GET').config.get('groups') == ['confluence-administrators']
    assert endpoint.route('spaceInfo', 'GET').handler.maximumNumberOfParameters == 2

    String namespace = profile == 'javax' ? 'javax' : 'jakarta'
    RestFixture fixture = loadProvider(namespace, loader)
    if (profile == 'both') {
        assert loadProvider('javax', loader).responseType() != fixture.responseType()
    } else {
        String absent = namespace == 'javax' ? 'jakarta' : 'javax'
        requireMissing(absent + '.ws.rs.core.Response', loader)
    }
    SchemeLocator noRead = new SchemeLocator()
    Map<?, ?> shortQuery = json(sendRequest(endpoint, fixture, [find: ' d '], noRead), 200)
    assert shortQuery == [ok: true, tooShort: true, minimum: 2, hits: []]
    assert noRead.requests.isEmpty()

    String factoryName = 'com.atlassian.sal.api.rdbms.TransactionalExecutorFactory'
    SchemeLocator notAvailable = new SchemeLocator()
    Map<?, ?> unavailable = json(sendRequest(endpoint, fixture, [format: 'json'], notAvailable), 500)
    assert unavailable.get('ok') == false
    assert unavailable.get('stage') == 'The database executor'
    assert unavailable.get('error').toString().contains('No statement was attempted')
    if (profile == 'no-sal') {
        requireMissing(factoryName, loader)
        assert unavailable.get('error').toString().contains('ClassNotFoundException')
        assert notAvailable.requests.isEmpty()
        return
    }
    assert notAvailable.requests == [factoryName]
    absentExecutorAndAbsentResultAreReadFailures(endpoint, fixture)
    pickerReadsOnlyTheCount(endpoint, fixture)
    spaceReportDistinguishesMissingAndPartial(endpoint, fixture)
    csvRequiresReadablePages(endpoint, fixture)
    pageLimitDistinguishesExactFitAndTruncation(endpoint, fixture)
    // The cap and JDBC cursor behavior are independent of the HTTP namespace.
    if (profile == 'javax') oversizedLimitStopsAtTheDocumentedMaximum(endpoint, fixture)
    emptyPagesAndFailedPagesAreNotInterchangeable(endpoint, fixture)
    schemaHeaderAndAggregateFailuresStayDistinct(endpoint, fixture)
    for (boolean broken : [false, true]) {
        ScriptedJdbc jdbc = new ScriptedJdbc()
        ReadOnlyExecutor readOnly = new ReadOnlyExecutor(connection: jdbc.find(broken))
        SchemeLocator locator = new SchemeLocator(factory: readOnly)
        RestFixture.Reply reply = sendRequest(endpoint, fixture, [find: ' Dev ', format: 'json'], locator)
        assert locator.requests == [factoryName]
        assert readOnly.factories == 1 && readOnly.callbacks == 1
        jdbc.assertSettled()
        Map<?, ?> response = json(reply, broken ? 500 : 200)
        if (broken) {
            assert response.get('ok') == false && response.get('stage') == 'The space search'
            assert response.get('error').toString().contains('SQLException - catalogued read failed')
        } else {
            assert response.get('ok') == true && response.get('more') == false
            assert response.get('hits') == [[key: 'DEV', name: 'Dev & Ops', status: 'CURRENT', pages: '8']]
        }
    }
}

String profile = System.getProperty('fixture.profile')
assert profile in ['javax', 'jakarta', 'both', 'no-sal']
runProfile(profile)
println "SpaceInfo platform contracts passed: ${profile}"
