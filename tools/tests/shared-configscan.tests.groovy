/* The code under shared/configscan that the endpoint suites do not reach on
 * their own: the request and answer helpers of the POST branch, the minimal
 * report's CSV and HTML, the SAL read-only helpers and the edge cases of the
 * renderers. Evaluated by both endpoint suites against the classes cut from the
 * generated endpoint, with `product` bound to 'jira' or 'confluence'. */
import java.lang.reflect.Proxy

String product = binding.getVariable('product')
int checks = 0
def verify = { boolean condition, String description ->
    assert condition : description
    checks++
}
def refused = { Class type, Closure action ->
    try {
        action.call()
    } catch (Throwable error) {
        return type.isInstance(error) ? error : null
    }
    return null
}

/* ---- Http ---------------------------------------------------------------- */

/* Offline neither JAX-RS namespace exists, so both lookups are made and the
 * second one's failure is what comes back. */
Throwable noJaxRs = refused(ClassNotFoundException) { Http.resolveResponseClass() }
verify(noJaxRs != null && noJaxRs.getMessage().contains('javax.ws.rs.core.Response'),
    'without jakarta the javax Response is tried, and its absence reported')

class SharedFakeResponse {
    static List<String> calls = []
    static SharedFakeResponse ok(Object entity) { calls = ['ok', String.valueOf(entity)]; new SharedFakeResponse() }
    static SharedFakeResponse status(Object code) { calls = ['status=' + code]; new SharedFakeResponse() }
    SharedFakeResponse entity(Object entity) { calls << String.valueOf(entity); this }
    SharedFakeResponse type(Object type) { calls << 'type=' + type; this }
    Object build() { new ArrayList<String>(calls) }
}

/* The platform has exactly one of the two namespaces. Defined here one after
 * the other, the lookup takes javax while jakarta is missing and jakarta as
 * soon as it is there. */
GroovyClassLoader httpLoader = (GroovyClassLoader) Http.getClassLoader()
httpLoader.parseClass('package javax.ws.rs.core\nclass Response {}')
verify(Http.resolveResponseClass().getName() == 'javax.ws.rs.core.Response', 'without jakarta the javax Response is used')
httpLoader.parseClass('package jakarta.ws.rs.core\nclass Response {}')
verify(Http.resolveResponseClass().getName() == 'jakarta.ws.rs.core.Response', 'with jakarta present it wins')

long started = System.currentTimeMillis()
List<String> refusal = (List<String>) Http.failure(SharedFakeResponse, 409, 'read', 'why not', started)
Map refusalJson = (Map) new groovy.json.JsonSlurper().parseText(refusal[1])
verify(refusal[0] == 'status=409' && refusal[2] == 'type=' + Http.JSON, 'a failure answers with its status as JSON')
verify(refusalJson.ok == false && refusalJson.written == false && refusalJson.stage == 'read' &&
    refusalJson.error == 'why not' && refusalJson.executionMs instanceof Number, 'a failure says nothing was written, where and why')

List<String> answered = (List<String>) Http.answer(SharedFakeResponse, [done: true] as Map<String, Object>, started)
Map answeredJson = (Map) new groovy.json.JsonSlurper().parseText(answered[1])
verify(answered[0] == 'ok' && answeredJson.done == true && answeredJson.executionMs instanceof Number,
    'an answer is a 200 with its data and the time it took')

/* ---- Cx: the POST body ----------------------------------------------------- */

Map<String, Object> read = Cx.readRequest(null)
verify(read.status == 400 && read.error.contains('empty') && !read.containsKey('request'), 'no body is refused')
verify(Cx.readRequest('   ').status == 400, 'a blank body is refused')
read = Cx.readRequest('x' * (Cx.MAX_PAYLOAD_CHARS + 1))
verify(read.status == 413 && read.error.contains(String.valueOf(Cx.MAX_PAYLOAD_CHARS)), 'an oversized body is refused before parsing')
read = Cx.readRequest('{not json')
verify(read.status == 400 && read.error.startsWith('The request body is not valid JSON: '), 'malformed JSON is refused by type only')
read = Cx.readRequest('[1, 2]')
verify(read.status == 400 && read.error == 'The request body must be a JSON object.', 'a JSON array is refused')
read = Cx.readRequest(new StringBuilder('{"spaceKey": "DOC", "nested": {"a": 1}}'))
verify(read.request == [spaceKey: 'DOC', nested: [a: 1]] && !read.containsKey('status'), 'a JSON object is the request')
Map rawRow = ['null': 'literal', (7): 'seven', (null): 'discard']
verify(Cx.rowsOf([items: [rawRow]], 'items') == [['7': 'seven', 'null': 'literal']] && rawRow.containsKey(null),
    'an unnamed field cannot overwrite the literal null key or mutate the input')
verify(Cx.cell(null) == '<td></td>' && Cx.cell('') == '<td></td>', 'missing cell content keeps the column in place')

/* ---- Cx: the answer of a write -------------------------------------------- */

RemarkRead failedRead = new RemarkRead().fail('The table changed shape.')
Map<String, Object> stopped = Cx.readRefusal(failedRead, 'DOC', 'Config', started)
verify(stopped.ok == false && stopped.written == false && stopped.stage == 'read' &&
    stopped.error == 'The table changed shape.' && stopped.remarkRead == RemarkRead.FAILED &&
    stopped.remarkReadDetail == failedRead.asMap() && stopped.spaceKey == 'DOC' && stopped.title == 'Config' &&
    stopped.executionMs instanceof Number, 'a refused read answers with the read and nothing written')

RemarkRead parsedRead = new RemarkRead(outcome: RemarkRead.PARSED)
ExportOutcome draft = new ExportOutcome()
ExportOutcome fresh = new ExportOutcome()
verify(draft.sections.isEmpty() && draft.orphanKeys.isEmpty() && draft.warnings.isEmpty(),
    'an export starts with empty sections, orphan keys and warnings')
draft.sections.add([title: 'Projects'] as Map<String, String>)
draft.orphanKeys.add('gone')
draft.warnings.add('Incomplete source')
verify(fresh.sections.isEmpty() && fresh.orphanKeys.isEmpty() && fresh.warnings.isEmpty(),
    'accumulating an export does not contaminate a second export')
ExportOutcome outcome = new ExportOutcome(remarksRead: 3, remarksCarried: 2, orphanKeys: ['gone'])
Map<String, Object> response = [ok: true] as Map<String, Object>
Cx.putWriteOutcome(response, 'kept', [applied: true, reason: 'same parent'], parsedRead, outcome)
verify(response.keySet().toList() == ['ok', 'parentMove', 'parentApplied', 'parentAppliedReason', 'remarkRead',
    'remarkReadDetail', 'remarksRead', 'remarksCarried', 'orphanedRemarks', 'orphanedKeys'],
    'the write outcome is added in the order the export form reads it')
verify(response.parentMove == 'kept' && response.parentApplied == true && response.parentAppliedReason == 'same parent' &&
    response.remarkRead == RemarkRead.PARSED && response.remarksRead == 3 && response.remarksCarried == 2 &&
    response.orphanedRemarks == 1 && response.orphanedKeys == ['gone'], 'and carries the parent and remark counts')

Map<String, Object> pages = Cx.pagesAnswer('DOC', [ok: true, pages: [[id: '1']], truncated: false, error: null])
verify(pages == [ok: true, action: 'pages', spaceKey: 'DOC', pages: [[id: '1']], truncated: false] &&
    pages.keySet().toList() == ['ok', 'action', 'spaceKey', 'pages', 'truncated'], 'a page search answers with the pages, in order')

/* ---- Cx: small edges ------------------------------------------------------- */

verify(Cx.parentProblem('42', 'Parent', 'Report') == Cx.PARENT_BOTH, 'an id and a title together are refused')
verify(Cx.parentProblem(null, 'P' * (Cx.MAX_TITLE_CHARS + 1), 'Report').contains('parent page title exceeds'),
    'an overlong parent title is refused')
verify(Cx.plainText(null) == '' && Cx.isEmptyCell(null) && !Cx.isRemarkSeed(null) && Cx.cellsOf(null).isEmpty(),
    'the cell helpers take a missing cell as empty')
verify(Cx.copyMap(null).isEmpty(), 'copying no map gives an empty one')
verify(Cx.linkCell(null, 'not <linked>') == 'not &lt;linked&gt;', 'without a link the note stands in, escaped')
verify(Cx.shareBudget([5, 1, 3], 6) == [3, 1, 2], 'the budget serves the small sizes in full and splits the rest')
verify(Cx.parentProblem('42', null, 'Report') == '' && Cx.parentProblem(null, 'Archive', null) == '',
    'the move check accepts either a selected parent or a parent title independently')
verify(Cx.errorDetail(new IOException()) == 'IOException' &&
    Cx.errorDetail(new IOException('  ')) == 'IOException' &&
    Cx.errorDetail(new IOException('  transport closed  ')) == 'IOException: transport closed',
    'a transport diagnostic omits missing messages and trims real ones')
verify(Cx.linkCell(' ', ' ') == '' && Cx.linkCell(null, null) == '', 'no usable URL or explanation yields an empty cell')
verify(Cx.linkCell('https://example.invalid/view?a=1&b=2', 'ignored') ==
    '<a href="https://example.invalid/view?a=1&amp;b=2">open</a>', 'a link takes precedence and its attribute is escaped')
verify(Cx.flag([value: ' TRUE '], 'value') && !Cx.flag([value: 'false'], 'value') && !Cx.flag([:], 'value') && !Cx.flag(null, 'value'),
    'text booleans are normalized while missing options remain false')
verify(Cx.str(null, 'name', 'Untitled') == 'Untitled' && Cx.sub(null, 'item').isEmpty() && Cx.rowsOf(null, 'rows').isEmpty(),
    'an omitted optional payload falls back to defaults')
verify(Cx.textsOf([values: ['retained', null, 'second']], 'values') == ['retained', 'second'] && Cx.textsOf(null, 'values').isEmpty(),
    'optional list entries are skipped without affecting the order of real entries')
verify(Cx.cellsOf('<td></td><td>next</td>') == ['', 'next'], 'an empty cell still occupies one column')
verify(Cx.cellsOf('<td/><td>retained</td><th />') == ['', 'retained', ''],
    'self-closing storage cells retain their column positions')
verify(!Cx.isRemarkSeed('<p>Administrator note') && !Cx.isRemarkSeed('<p>Administrator note</p>'),
    'both a wrapped administrator note and truncated markup are non-seed text')
verify(Cx.hasNestedTableBody('<tbody><tr><td><table><tbody>') &&
    !Cx.hasNestedTableBody('<tbody><tr><td>one</td></tr></tbody><tbody></tbody>'),
    'a truncated nested table still trips the guard; consecutive tables do not')

/* ---- MinimalReport --------------------------------------------------------- */

verify(MinimalReport.requestedKeys('DOC').isEmpty(), 'keys that are not a list name nothing')
verify(MinimalReport.requestedKeys([' DOC ', 'DOC', null, '', 'OPS']) == ['DOC', 'OPS'],
    'keys are trimmed, blanks dropped and each kept once, in order')
verify(MinimalReport.keysProblem([]).startsWith('No ' + Pc.SUBJECT + ' was selected'), 'no key is refused')
verify(MinimalReport.keysProblem((1..MinimalReport.MAX_KEYS + 1).collect { 'K' + it }).startsWith('More than ' + MinimalReport.MAX_KEYS),
    'too many keys are refused')
verify(MinimalReport.keysProblem(['DOC']) == null, 'a key within the limit is fine')

String pre = MinimalReport.prefix(product)
String twice = ConfigOverview.anchor(pre + 'start') + ConfigOverview.anchor(pre + 'start') + ConfigOverview.anchor(pre + 'end')
verify(refused(IllegalArgumentException) { MinimalReport.read(twice, product) } != null,
    'a minimal table with its start marker twice is refused')

List<List<String>> columns = MinimalReport.columns(product)
Map<String, Object> values = [:]
columns.each { List<String> column -> values.put(column.get(0), column.get(0) == 'key' ? 'K1' : 'v;' + column.get(0)) }
List<Map<String, Object>> minimalRows = [[minimal: values] as Map<String, Object>]
List<String> csv = MinimalReport.csv(product, minimalRows).readLines()
verify(csv.size() == 2 && csv[0] == columns.collect { Pc.csv(it.get(1)) }.join(';'), 'the CSV header names every column once')
verify(csv[1].startsWith('K1;') || csv[1].startsWith('"K1";'), 'the CSV row starts with the key')
List<Map<String, Object>> subjectRows = [[project: [key: 'K1'], minimal: values] as Map<String, Object>]
Map<String, Object> one = MinimalReport.payload(product, '2026-12-17', [title: 'T'], [scan: 'x'] as Map<String, Object>,
    'project', true, subjectRows, started)
verify(one.keySet().toList() == ['ok', 'report', 'product', 'reportVersion', 'generatedAt', 'instance', 'scan',
    'project', 'minimal', 'executionMs'] && one.product == product && one.reportVersion == Pc.VERSION &&
    one.project == [key: 'K1'] && one.minimal == values && one.executionMs instanceof Long,
    'a report for one subject carries it and its row, after what the product adds')
Map<String, Object> all = MinimalReport.payload(product, '2026-12-17', [title: 'T'], [:] as Map<String, Object>,
    'project', false, subjectRows, started)
verify(all.keySet().toList() == ['ok', 'report', 'product', 'reportVersion', 'generatedAt', 'instance', 'rows',
    'executionMs'] && all.rows.is(subjectRows), 'a report for all subjects carries the rows')
String page = MinimalReport.htmlPage(product, 'https://example.invalid', 'Minimal <report>', '2026-12-17', minimalRows)
verify(page.startsWith('<!DOCTYPE html>') && page.contains('<title>Minimal &lt;report&gt;</title>') &&
    page.contains('Generated 2026-12-17') && page.contains('<th>' + Pc.html(columns.get(0).get(1)) + '</th>') &&
    page.contains('</tbody></table>'), 'the minimal page is a complete document with one header cell per column')
verify(MinimalReport.cell(product, 'https://example.invalid', 'key', [state: 'partial', value: ' ']) == '',
    'an unmeasured key is not turned into a link or an asterisk')
verify(MinimalReport.cell(product, ' ', 'key', 'DOC') == 'DOC', 'a missing instance URL keeps the key as text')
String expectedPath = product == 'jira' ? '/projects/A%20B/issues' : '/display/A%20B/'
verify(MinimalReport.href(product, ' https://example.invalid/// ', ' A B ') == 'https://example.invalid' + expectedPath,
    'links trim the base and key, normalize trailing slashes and encode the key as one path segment')
verify(MinimalReport.href(product, 'https://example.invalid', null) == null &&
    MinimalReport.href(product, 'https://example.invalid', ' ') == null, 'no target is inferred for an absent key')
verify(MinimalReport.cell(product, 'https://example.invalid', 'key', '  ') == '',
    'a blank key is not turned into a link to the instance')
String emptyMinimal = MinimalReport.marker(product, 'start') + '<table><tbody></tbody></table>' + MinimalReport.marker(product, 'end')
verify(refused(IllegalArgumentException) { MinimalReport.read(emptyMinimal, product) }?.message == 'The minimal table has no header.',
    'a managed table with no header cannot be taken over')
String damagedMinimal = emptyMinimal.replace('</tbody>', '<tr><th>Key</th></tr><!-- detached note --></tbody>')
verify(refused(IllegalArgumentException) { MinimalReport.read(damagedMinimal, product) }?.message == 'The minimal table has no header.',
    'the writer refuses unexpected trailing content inside its table')
String existingMinimal = '<p>Administrator notes</p>'
List<Map<String, Object>> selected = [[key: 'K1'] as Map<String, Object>]
List<Map> reads = [[ok: true, id: '9', spaceKey: 'DOC', version: 3, storage: existingMinimal],
                   [ok: true, id: '9', spaceKey: 'DOC', version: 4, storage: existingMinimal]]
Map droppedTable = MinimalReport.update('9', 'DOC', { reads.remove(0) },
    { Map snapshot, String proposal ->
        assert snapshot.version == 3 && proposal.startsWith(existingMinimal)
        assert MinimalReport.unconfirmed(proposal, product, null, selected).isEmpty()
        [ok: true]
    }, { String storage -> MinimalReport.merge(storage, product, null, selected, null) },
    { String storage -> MinimalReport.unconfirmed(storage, product, null, selected) })
verify(reads.isEmpty() && droppedTable == [state: 'unknown', reason: 'The minimal table could not be confirmed after the write for K1. '],
    'a later Confluence version that lacks the submitted table names the unverified key')
List<String> stages = []
Map unverified = MinimalReport.update('9', 'DOC', {
    stages << 'read'
    [ok: true, id: '9', spaceKey: 'DOC', version: stages.size(), storage: stages.size() == 1 ? 'before' : 'after']
}, { Map snapshot, String proposal ->
    assert snapshot.version == 1 && proposal == 'after'
    stages << 'write'
    [ok: false, error: 'timeout']
}, { String body -> assert body == 'before'; 'after' }, { String body ->
    stages << 'check'
    assert body == 'after'
    null
})
verify(stages == ['read', 'write', 'read', 'check'] && unverified ==
    [state: 'unknown', reason: 'The minimal table could not be confirmed after the write. timeout'],
    'inconclusive readback after a timeout neither claims success nor retries the write')

/* ---- OverviewExport and ConfigOverview ------------------------------------- */

Map failedRead2 = OverviewExport.maintain(product, '7', '8', 'T', 'DOC', 'L', [], { throw new IllegalStateException('down') }, { p, m -> null })
verify(failedRead2.state == 'failed' && failedRead2.reason == 'Overview read: IllegalStateException: down',
    'an overview that cannot be read fails at the read')

List<Map<String, Object>> parsedPages = [[id: '1'] as Map<String, Object>, [id: '2'] as Map<String, Object>]
Map<String, Object> rebuilt = OverviewExport.rebuildAnswer([spaceKey: 'DOC', truncated: Boolean.FALSE] as Map<String, Object>,
    [state: 'updated', reason: null, pageVersion: 4, results: [[result: 'added'], [result: 'unread']]],
    parsedPages, parsedPages)
verify(parsedPages*.result == ['added', 'unread'], 'each child page carries what the rebuild did to it')
verify(rebuilt.ok == true && rebuilt.action == 'rebuild-overview' && rebuilt.spaceKey == 'DOC' &&
    rebuilt.complete == false && rebuilt.overview == [state: 'updated', reason: null, pageVersion: 4] &&
    rebuilt.counts.added == 1 && rebuilt.counts.unread == 1, 'an unread child page makes the rebuild incomplete')
Map<String, Object> cut = OverviewExport.rebuildAnswer([truncated: Boolean.TRUE] as Map<String, Object>,
    [state: 'updated', results: []], [], [])
verify(cut.complete == false, 'a cut child list makes the rebuild incomplete')
verify(OverviewExport.rebuildAnswer([truncated: Boolean.FALSE] as Map<String, Object>, [state: 'unchanged', results: []], [], []).complete == true,
    'a full list with every page read is complete')

String own = ConfigOverview.upsert('', product, '9', 'Config', 'DOC', 'Label', [])
verify(refused(IllegalArgumentException) { ConfigOverview.read(ConfigOverview.marker(product, 'end'), product, 'DOC') }?.message ==
    'Overview table markers are missing, duplicated or out of order.', 'an orphan end marker cannot start a new overview')
Map section = ConfigOverview.section([kind: 'roles'], 1, 'Roles', '2')
String linked = ConfigOverview.upsert(own, product, '9', 'Config', 'DOC', 'Label', [section])
String cellLink = ConfigOverview.link('Config', 'DOC', 'Roles (2)', section.anchor)
def confirmed = { String storage -> ConfigOverview.confirmed(storage, product, '9', 'Config', 'DOC', 'Label', [section]) }
verify(linked.contains(cellLink) && confirmed(linked), 'a new section is linked to the detail page')
verify(!confirmed(linked.replace(cellLink, 'Roles (2)')), 'a label without the page reference is not a confirmed link')
verify(!confirmed(linked.replace(cellLink, '<ri:page ri:content-title="Config"/>Roles (2)')),
    'a detached page reference and visible label do not constitute a section link')
String foreignHeader = own.replace('>' + (product == 'jira' ? 'Project' : 'Space') + '<', '>Other<')
verify(foreignHeader != own && refused(IllegalArgumentException) { ConfigOverview.read(foreignHeader, product, 'DOC') }?.getMessage() ==
    'Overview header is not this exporter\'s header.', 'an overview whose first column is not ours is refused')
String markerOnly = '<p>' + ConfigOverview.prefix(product) + 'orphan-column</p>'
verify(refused(IllegalArgumentException) { ConfigOverview.read(markerOnly, product, 'DOC') }?.message?.contains('markers'),
    'a managed prefix without valid enclosing markers is not an untouched page')
String noRows = own.replaceFirst(/(?s)<tbody>.*<\/tbody>/, '<tbody></tbody>')
String noHeaderCells = own.replaceFirst(/(?s)<tr>.*?<\/tr>/, '<tr></tr>')
verify(refused(IllegalArgumentException) { ConfigOverview.read(noRows, product, 'DOC') }?.message == 'Overview header is missing.',
    'a managed overview with no rows has no header')
verify(refused(IllegalArgumentException) { ConfigOverview.read(noHeaderCells, product, 'DOC') }?.message == 'Overview header row has no cells.',
    'an empty header row is refused before matching the product heading')
verify(refused(IllegalArgumentException) { ConfigOverview.read(own.replace('</tbody>', '<!-- detached note --></tbody>'), product, 'DOC') }?.message ==
    'Overview header is missing.', 'the writer refuses trailing content in its managed table')
String crossSpace = ConfigOverview.upsert('', product, '9', 'Config', 'ARCHIVE', 'Label', [])
Map rebuiltAcrossSpaces = ConfigOverview.rebuild(crossSpace, product, 'DOC', [[id: '10', title: 'Config', label: 'Current', sections: []] as Map<String, Object>])
verify(rebuiltAcrossSpaces.added == 1 && ConfigOverview.exported(rebuiltAcrossSpaces.body as String, product, 'DOC') ==
    [[id: '9', title: 'Config', space: 'ARCHIVE'], [id: '10', title: 'Config', space: 'DOC']],
    'a matching page title in another space does not claim the local export')

/* ---- ExportLog ------------------------------------------------------------- */

verify(ExportLog.stamp() ==~ /\d{4}-\d{2}-\d{2} \d{2}:\d{2} UTC/, 'the log stamp is minutes in UTC')
class SharedBrokenFactory {
    Object createGlobalSettings() { throw new IllegalStateException('locked') }
}
/* A loader that knows the factory type by name, as the platform does. */
GroovyClassLoader platform = new GroovyClassLoader(ExportLog.classLoader)
int split = ExportLog.FACTORY.lastIndexOf('.')
platform.parseClass('package ' + ExportLog.FACTORY.substring(0, split) + '\ninterface ' + ExportLog.FACTORY.substring(split + 1) + ' {}')
Map<String, Object> opened = ExportLog.open([platform], { Class type -> new SharedBrokenFactory() })
verify(opened.ok == false && opened.error.startsWith('The global settings could not be opened: IllegalStateException') && opened.error.contains('locked'),
    'a settings store that cannot open its global settings is reported, not thrown: ' + opened.error)
class SharedUnreadableSettings {
    Map<String, Object> values = [:]
    Object put(String key, Object value) { values[key] = value }
    Object get(String key) { throw new IllegalStateException('read refused') }
}
Map<String, Object> written = ExportLog.write(new SharedUnreadableSettings(), product, 'K',
    ExportLog.entry(product, 'K', 'now', 'me', [:]))
verify(written.state == 'unknown' && written.reason.startsWith('The export log entry was written but could not be read back: '),
    'an entry that cannot be read back is unknown, not recorded')

/* ---- SalReadOnly ----------------------------------------------------------- */

interface SharedCallback {
    Object execute(Object connection)
    Object somethingElse()
}

/* Only the Confluence endpoints read the database. */
if (product == 'confluence') {
/* The executor factory type exists offline only once it is defined here. */
Map<String, Object> missingType = SalReadOnly.factory({ Class type -> 'never' }, 'none')
verify(missingType.factory == null && missingType.failure.startsWith('The SAL read-only executor factory could not be obtained: ClassNotFoundException') &&
    missingType.failure.endsWith('. No statement was attempted.'), 'a factory type that does not resolve is a failure with its reason')
int dot = SalReadOnly.EXECUTOR_FACTORY.lastIndexOf('.')
((GroovyClassLoader) SalReadOnly.getClassLoader()).parseClass('package ' + SalReadOnly.EXECUTOR_FACTORY.substring(0, dot) +
    '\ninterface ' + SalReadOnly.EXECUTOR_FACTORY.substring(dot + 1) + ' {}')
List<Class> located = []
Map<String, Object> found = SalReadOnly.factory({ Class type -> located << type; 'the factory' }, 'none')
verify(found == [factory: 'the factory', failure: null] && located*.name == [SalReadOnly.EXECUTOR_FACTORY],
    'the located component is the factory, looked up by its type')
verify(SalReadOnly.factory({ Class type -> null }, 'nothing came back') == [factory: null, failure: 'nothing came back'],
    'a type that resolves to no component fails with the endpoint\'s wording')

verify(SalReadOnly.why(null) == null, 'no error has no line')
verify(SalReadOnly.why(new IllegalStateException()) == 'IllegalStateException', 'an error without a message is its type')
verify(SalReadOnly.why(new IllegalStateException('  gone  ')) == 'IllegalStateException - gone', 'the message is trimmed')
String clamped = SalReadOnly.why(new IllegalStateException('m' * 400))
verify(clamped.length() == 300 + ' [clamped]'.length() && clamped.endsWith(' [clamped]'), 'a long error is clamped at 300')

Object callback = SalReadOnly.callback(SharedCallback, 'shared-callback', { Object connection -> 'ran on ' + connection })
verify(callback instanceof SharedCallback && Proxy.isProxyClass(callback.getClass()), 'the callback implements the interface by proxy')
verify(((SharedCallback) callback).execute('c1') == 'ran on c1', 'execute runs the body on the connection')
verify(callback.toString() == 'shared-callback', 'toString is the label')
verify(callback.hashCode() == System.identityHashCode(callback), 'hashCode is identity')
verify(callback.equals(callback) && !callback.equals('other'), 'equals is identity')
verify(((SharedCallback) callback).somethingElse() == null, 'any other method does nothing')

/* A catalogue that knows the table only in upper case, as Oracle folds it. */
List<String> asked = []
def resultSet = { List<String> names ->
    Iterator<String> rows = names.iterator()
    String current = null
    return [next: { -> rows.hasNext() ? { current = rows.next(); true }() : false },
            getString: { String column -> current },
            close: { -> null }] as java.sql.ResultSet
}
java.sql.DatabaseMetaData meta = [getColumns: { String catalog, String schema, String table, String column ->
    asked << table
    return resultSet(table == 'SPACES' ? ['SPACEID', null, 'SpaceKey'] : [])
}] as java.sql.DatabaseMetaData
java.sql.Connection connection = [getMetaData: { -> meta }] as java.sql.Connection
Set<String> present = SalReadOnly.columns(connection, 'Spaces')
verify(asked == ['spaces', 'SPACES'] && present == ['spaceid', 'spacekey'] as Set, 'both spellings are tried, lower case first')
verify(SalReadOnly.missing(present, ['SPACEID', 'spacename', 'SpaceKey']) == ['spacename'], 'missing columns are named as asked')
asked.clear()
java.sql.DatabaseMetaData lower = [getColumns: { String catalog, String schema, String table, String column ->
    asked << table
    return resultSet(['id'])
}] as java.sql.DatabaseMetaData
verify(SalReadOnly.columns([getMetaData: { -> lower }] as java.sql.Connection, 'T') == ['id'] as Set && asked == ['t'],
    'the first spelling that answers wins')
}

/* ---- Render, Nd and Pc edges ----------------------------------------------- */

Map<String, List<String>> many = new LinkedHashMap<String, List<String>>()
String partialPaths = Render.summaryCard('note', [Missing: [null, ' ', 'A & B']], 'Lead.', 'note', 'notes')
verify(partialPaths.contains('3 notes') && partialPaths.contains('A &amp; B') && !partialPaths.contains('null'),
    'unnamed occurrences count but only actual paths are displayed and escaped')
verify(Report.summarise([Global: [null], Empty: [], Local: ['Area']]) ==
    ['Global', 'Empty [0 items, first: ]', 'Area: Local'], 'summary distinguishes an unknown location from an empty group')
verify(Pc.humanKind('parentX', 'parent') == 'X', 'a one-letter suffix survives removal of the parent kind')
(1..201).each { many.put('kind ' + it, ['Section > item ' + it]) }
String card = Render.summaryCard('note', many, 'Lead.', 'note', 'notes')
verify(card.contains('<strong>201 notes.</strong>') && card.contains('1 further kinds are not listed here.'),
    'a card lists at most 200 kinds and says how many more there are')
verify(Render.subTable([], 'kind') == '', 'no rows give no table')
StringBuilder none = new StringBuilder()
Render.emitTables([], 0, 'kind', false, none)
verify(none.length() == 0, 'no members emit nothing')
verify(Render.sectionTable(Nd.of('section', 'Empty'), false).contains('Nothing to tabulate.'), 'an empty section says so')
Nd incomplete = Nd.of('scheme', 'Partly read scheme').add(Nd.of('rule', 'Rule read before failure')).failed('Rules unavailable')
Nd complete = Nd.of('scheme', 'Complete scheme').add(Nd.of('rule', 'Known rule'))
String schemeTable = Render.sectionTable(Nd.of('section', 'Schemes').add(incomplete).add(complete), false)
verify(schemeTable.contains('Partly read scheme') && schemeTable.contains('Rule read before failure') &&
    schemeTable.contains('Complete scheme') && schemeTable.contains('Known rule') && schemeTable.contains('col-state'),
    'the section table retains the failed record as well as any children read before the failure')
StringBuilder nestedTable = new StringBuilder()
Render.emitTables([incomplete, complete], 0, 'schemes', false, nestedTable)
verify(nestedTable.toString().contains('Partly read scheme</td><td class="col-level"></td>') &&
    nestedTable.toString().contains('Rule read before failure') && nestedTable.toString().contains('Known rule'),
    'mixed nested records keep the failed parent in its own ragged row without inventing a child label')
List<List<Nd>> chains = [[Nd.of('lone', 'a')], [Nd.of('parentOne', 'p'), Nd.of('leafKind', 'x')],
                         [Nd.of('parentTwo', 'q'), Nd.of('leafKind', 'y')]]
verify(Render.levelHeader(chains, 1, 'owner') == Pc.humanKind('leafKind', null),
    'a level under parents of different kinds is named from its own kind alone')
Nd holder = Nd.of('holder', 'h').addAll([Nd.of('a', '1'), Nd.of('b', '2')])
verify(holder.children*.label == ['1', '2'] && Nd.of('holder', 'h').addAll(null).children.isEmpty(), 'addAll adds in order and takes null')
verify(Pc.humanKind(' ', null) == 'Item' && Pc.humanKind('fieldEntry', 'fieldEntry') == 'Field entry',
    'no kind is an item, and a kind the level above fully repeats keeps its name')
verify(Pc.urlPath(null) == '' && Pc.urlPath('A B+C') == 'A%20B%2BC' && Pc.urlQuery('a b') == 'a+b',
    'paths encode a space as %20, queries as +')
verify(Pc.humanKind('WorkflowScheme', null) == 'Workflow scheme', 'an initial capital letter is part of the first word')
Nd noNote = Nd.of('workflow', 'Unnamed').note(' ').failed(null)
Nd noReason = Nd.of('scheme', 'Unconfigured').absent(null)
verify(noNote.notes.isEmpty() && noNote.diagnostics.isEmpty() && noNote.state == Pc.UNREADABLE &&
    noReason.state == Pc.ABSENT && noReason.value == null, 'empty observations do not fabricate messages or erase state')
Map<String, List<String>> namedNotes = [:]
Map<String, List<String>> namedDiagnostics = [:]
Nd workflow = Nd.of('workflow', 'Workflow').note('Inherited').failed('Unavailable')
workflow.collectNotes(null, namedNotes)
workflow.collectDiagnostics(null, namedDiagnostics)
verify(namedNotes == [Inherited: ['Workflow']] && namedDiagnostics == [Unavailable: ['Workflow']],
    'collecting without a parent starts the diagnostic path at the named node')
verify(Render.levelHeader([[Nd.of('workflow', 'Draft')]], 1, 'workflow') == 'Aspect',
    'an empty level in a ragged table has no specific kind')
verify(Render.levelHeader([[Nd.of('workflow', 'Draft'), Nd.of('status', 'Open')],
    [Nd.of('workflow', 'Published'), Nd.of('status', 'Closed')]], 1, 'workflow') == 'Status',
    'siblings from different records of the same kind keep the shared header')

println "SHARED CONFIGSCAN ${product}: ${checks} checks passed"
