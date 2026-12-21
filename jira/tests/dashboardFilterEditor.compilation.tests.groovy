// Full-script compilation under a static checker, with minimal platform boundary stubs.
// These stubs test ScriptRunner DSL/type-check integration, not actual Jira API compatibility.
import groovy.transform.TypeChecked
import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import org.codehaus.groovy.control.CompilerConfiguration
import org.codehaus.groovy.control.customizers.ASTTransformationCustomizer

def platform = new GroovyClassLoader(getClass().classLoader)
[
    'com.atlassian.jira.component.ComponentAccessor': 'class ComponentAccessor { static Object jiraAuthenticationContext; static Object globalPermissionManager; static Object ofBizDelegator; static Map components = [:]; static Object getComponent(Class type) { components[type] }; static Object getOSGiComponentInstanceOfType(Class type) { components[type] } }',
    'com.atlassian.webresource.api.UrlMode': 'enum UrlMode { RELATIVE }',
    'com.atlassian.webresource.api.WebResourceUrlProvider': 'interface WebResourceUrlProvider { String getStaticPluginResourceUrl(String moduleKey, String resourceName, UrlMode mode) }',
    'com.atlassian.query.Query': 'interface Query {}',
    'com.atlassian.jira.user.ApplicationUser': 'interface ApplicationUser { String getKey(); String getDisplayName() }',
    'com.atlassian.jira.util.MessageSet': 'interface MessageSet { Set<String> getErrorMessages(); boolean hasAnyErrors() }',
    'com.atlassian.jira.issue.search.SearchRequest': '''class SearchRequest {
        com.atlassian.query.Query query
        String name
        com.atlassian.jira.user.ApplicationUser owner
    }''',
    'com.atlassian.jira.bc.issue.search.SearchService': '''
import com.atlassian.query.Query
import com.atlassian.jira.util.MessageSet
import com.atlassian.jira.user.ApplicationUser
interface SearchService {
    String getJqlString(Query query)
    ParseResult parseQuery(ApplicationUser user, String jql)
    MessageSet validateQuery(ApplicationUser user, Query query)
    final class ParseResult {
        final Query query
        final MessageSet errors
        ParseResult(Query query, MessageSet errors) { this.query = query; this.errors = errors }
        // Jira 11.3.1 determines validity from MessageSet, not from the query object.
        boolean isValid() { !errors.hasAnyErrors() }
    }
}''',
    'com.adaptavist.hapi.jira.users.Users': 'class Users { static com.atlassian.jira.user.ApplicationUser loggedInUser }',
    'com.atlassian.jira.issue.search.SearchRequestManager': '''interface SearchRequestManager {
        SearchRequest getSearchRequestById(Long id)
        SearchRequest update(com.atlassian.jira.user.ApplicationUser user, SearchRequest filter)
    }''',
    'com.atlassian.jira.permission.GlobalPermissionKey': 'class GlobalPermissionKey { static final Object ADMINISTER = new Object() }',
    'com.atlassian.beehive.ClusterLock': 'interface ClusterLock extends java.util.concurrent.locks.Lock {}',
    'com.atlassian.beehive.ClusterLockService': 'interface ClusterLockService { ClusterLock getLockForName(String name) }',
    'jakarta.ws.rs.core.MultivaluedMap': 'interface MultivaluedMap<K,V> { V getFirst(K key) }',
    'jakarta.servlet.http.HttpSession': 'interface HttpSession { Object getAttribute(String key); void setAttribute(String key, Object value) }',
    'jakarta.servlet.http.HttpServletRequest': 'interface HttpServletRequest { HttpSession getSession(boolean create); String getHeader(String key); String getContentType() }',
    'jakarta.ws.rs.core.Response': '''class Response {
        int status
        Object entity
        String mediaType
        Map<String, String> headers
        static Builder status(int code) { new Builder(code:code) }
        static class Builder {
            int code; Object content; String mediaType
            Map<String, String> headers = [:]
            Builder type(String value) { mediaType = value; this }
            Builder header(String key, String value) { headers[key] = value; this }
            Builder entity(Object value) { content = value; this }
            Response build() { new Response(status:code, entity:content, mediaType:mediaType, headers:headers) }
        }
    }''',
    'com.onresolve.scriptrunner.runner.rest.common.CustomEndpointDelegate': '''
abstract class CustomEndpointDelegate extends Script {
    final Map<String, Map> routes = [:]
    Object methodMissing(String name, Object args) {
        Object[] values = (Object[]) args
        routes[name] = [config: values[0], handler: values[1]]
        null
    }
}'''
].each { name, code ->
    String pkg = name.substring(0, name.lastIndexOf('.'))
    platform.parseClass('package ' + pkg + '\n' + code)
}
def config = new CompilerConfiguration()
config.addCompilationCustomizers(new ASTTransformationCustomizer(TypeChecked))
def checked = new GroovyClassLoader(platform, config)
String path = args ? args[0] : 'jira/dashboardFilterEditor.groovy'
Class scriptType = checked.parseClass(new File(path))
def script = scriptType.getDeclaredConstructor().newInstance()
script.run()
assert script.routes.keySet() == ['dashboardFilterEditor', 'dashboardFilterEditorSave'] as Set
assert script.routes.dashboardFilterEditor.config.httpMethod == 'GET'
assert script.routes.dashboardFilterEditorSave.config.httpMethod == 'POST'
script.routes.each { name, route ->
    assert route.config.groups == ['jira-administrators']
    assert route.handler.maximumNumberOfParameters == 3
}
println 'PASS: complete script compiles with TypeChecked and registers both admin routes'

Class live = checked.loadClass('DashboardFilterLive')
Class resourceProviderType = platform.loadClass('com.atlassian.webresource.api.WebResourceUrlProvider')
Class accessor = platform.loadClass('com.atlassian.jira.component.ComponentAccessor')
String nativeLoader = '/jira/s/cache/11030013/version/10.17.0/_/download/resources/com.onresolve.jira.groovy.groovyrunner:vs/vs/loader.js'
accessor.components[resourceProviderType] = [getStaticPluginResourceUrl:{ String moduleKey, String resourceName, mode ->
    assert moduleKey == 'com.onresolve.jira.groovy.groovyrunner:vs'
    assert resourceName == 'vs/loader.js' && mode.toString() == 'RELATIVE'
    nativeLoader
}].asType(resourceProviderType)
assert live.monacoBase() == nativeLoader - '/loader.js'
String html = live.page('test-token')
assert html.startsWith('<!doctype html><html lang="de">') && html.endsWith('</script></html>')
assert html.contains("const csrf = 'test-token';") && !html.contains('__VERSION__')
String outputPath = System.getenv('DASHBOARD_EDITOR_HTML')
if (outputPath) new File(outputPath).setText(html, 'UTF-8')
assert html.contains('Speichern \u00e4ndert')
assert html.contains('Filterpr\u00e4ferenzen')
assert !html.contains('\\u00e4')
assert new File(path).bytes.every { (it & 0xff) < 128 }
def users = platform.loadClass('com.adaptavist.hapi.jira.users.Users')
def userType = platform.loadClass('com.atlassian.jira.user.ApplicationUser')
def admin = [getKey: { 'test-admin' }, getDisplayName: { 'Admin' }].asType(userType)
users.loggedInUser = admin
accessor.globalPermissionManager = [hasPermission: { key, user -> true }]
Map attributes = [:]
def session = [getAttribute: { key -> attributes[key] }, setAttribute: { key, value -> attributes[key] = value }].asType(platform.loadClass('jakarta.servlet.http.HttpSession'))
def request = [getSession: { boolean create -> session }].asType(platform.loadClass('jakarta.servlet.http.HttpServletRequest'))
def params = [getFirst: { String key -> null }].asType(platform.loadClass('jakarta.ws.rs.core.MultivaluedMap'))
def rendered = script.routes.dashboardFilterEditor.handler.call(params, '', request)
assert rendered.status == 200
assert rendered.mediaType == 'text/html; charset=UTF-8'
assert rendered.headers == ['X-Dashboard-Filter-Editor-Version':'1.3.1', 'Cache-Control':'no-store', 'X-Content-Type-Options':'nosniff']
assert rendered.entity.contains('const csrf = \'')
assert attributes['dashboardFilterEditor.csrf']
assert rendered.entity.contains(attributes['dashboardFilterEditor.csrf'])
accessor.globalPermissionManager = [hasPermission: { key, user -> false }]
assert script.routes.dashboardFilterEditor.handler.call(params, '', request).status == 403
assert script.routes.dashboardFilterEditorSave.handler.call(params, '{}', request).status == 403
println 'PASS: umlauts render correctly; GET creates CSRF session; both routes reject non-admins'

// Compile the exact JSON-to-Map boundary and save call with checking enabled.
String endpointSource = new File(path).getText('UTF-8')
assert endpointSource.contains('Map input = (Map) parsedInput')
String start = endpointSource.substring(endpointSource.indexOf('        Object parsedInput'), endpointSource.indexOf("        if (params.getFirst('action') == 'validate')"))
Class boundary = checked.parseClass("""
import groovy.json.JsonSlurper
class DashboardSaveBoundaryCheck {
    static Map execute(String body, Closure read, Closure parse, Closure validate, Closure persist) {
${start}
        return DashboardFilterSupport.save(input, read, parse, validate, persist, { Object query -> query.toString() })
    }
}
""")
assert boundary.execute('{"filterId":"1","originalJql":"old","jql":"new"}', { Long id -> null }, { String jql -> [:] }, { q -> null }, { f -> null }).status == 404
try {
    boundary.execute('[]', { -> }, { -> }, { -> }, { -> })
    assert false: 'JSON arrays must be rejected before the save call'
} catch (IllegalArgumentException expected) { }
println 'PASS: exact JSON boundary and save signature compile with checking enabled; non-object JSON rejected'

// Verify the actual GET parameter/session operations without skipping type checks.
String getStart = endpointSource.substring(endpointSource.indexOf('        String action = params.getFirst'), endpointSource.indexOf('        if (action =='))
String sessionStart = endpointSource.substring(endpointSource.indexOf('        HttpSession session = request.getSession(true)'), endpointSource.indexOf('        DashboardFilterLive.response(200, DashboardFilterLive.page'))
Class typedRequestCheck = checked.parseClass("""
import jakarta.ws.rs.core.MultivaluedMap
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpSession
class DashboardRequestTypeCheck {
    static String execute(MultivaluedMap<String, String> params, HttpServletRequest request) {
${getStart}
${sessionStart}
        return token
    }
}
""")
assert typedRequestCheck.execute(params, request) == attributes['dashboardFilterEditor.csrf']
println 'PASS: query and session operations compile with Jakarta types and checking enabled'

// Type-check the exact membership expression and typed Jira writer callbacks.
String membership = endpointSource.substring(endpointSource.indexOf('            if (dashboard.status'), endpointSource.indexOf("                return DashboardFilterLive.response(409, [error: 'Filter geh"))
String validateCallback = endpointSource.readLines().find { it.contains('{ Query query -> search.validateQuery') }.trim().replaceAll(/,$/, '')
String persistCallback = endpointSource.readLines().find { it.contains('{ SearchRequest filter -> manager.update') }.trim()
persistCallback = persistCallback.replaceAll(/,$/, '')
checked.parseClass("""
import com.atlassian.query.Query
import com.atlassian.jira.issue.search.SearchRequest
import com.atlassian.jira.issue.search.SearchRequestManager
import com.atlassian.jira.bc.issue.search.SearchService
import com.atlassian.jira.user.ApplicationUser
class DashboardWriteTypesCheck {
    static boolean membership(Map dashboard, Long filterId) {
${membership}
            return false
        }
        return true
    }
    static List callbacks(ApplicationUser user, SearchService search, SearchRequestManager manager) {
        return [${validateCallback}, ${persistCallback}]
    }
}
""")
println 'PASS: exact membership expression and Jira validation/update callbacks compile with checking enabled'

Class searchType = platform.loadClass('com.atlassian.jira.bc.issue.search.SearchService')
int validations = 0
Class queryType = platform.loadClass('com.atlassian.query.Query')
Class messageType = platform.loadClass('com.atlassian.jira.util.MessageSet')
Class parseType = platform.loadClass('com.atlassian.jira.bc.issue.search.SearchService$ParseResult')
def messages = { String... errors ->
    java.lang.reflect.Proxy.newProxyInstance(platform, [messageType] as Class[], { proxy, method, arguments ->
        switch (method.name) {
            case 'getErrorMessages': return errors.toList().toSet()
            case 'hasAnyErrors': return errors.length > 0
            case 'toString': return 'Errors: ' + errors.toList()
            default: throw new AssertionError('Unexpected MessageSet call: ' + method.name)
        }
    } as java.lang.reflect.InvocationHandler)
}
def parsedQuery = { query, errors -> parseType.getConstructor(queryType, messageType).newInstance(query, errors) }
def oldQuery = [toString: { 'NOT serialized JQL (old)' }].asType(queryType)
def newQuery = [toString: { 'NOT serialized JQL (new)' }].asType(queryType)
def emptyErrors = messages()
def parseErrors = messages('Syntax error')
def queryErrors = messages('Unknown project')
def service = [parseQuery: { user, jql -> jql == 'BROKEN' ? parsedQuery(null, parseErrors) : parsedQuery(newQuery, emptyErrors) },
               validateQuery: { user, query -> validations++; validations == 1 ? emptyErrors : queryErrors }].asType(searchType)
accessor.components[searchType] = service
assert live.validateJql(' ').valid == false
assert live.validateJql('BROKEN').errors == ['Syntax error']
assert validations == 0
assert live.validateJql('project = TEST').valid == true
assert live.validateJql('project = MISSING').errors == ['Unknown project']
println 'PASS: validator distinguishes empty input, parse errors, semantic errors and valid queries'

assert html.contains('Version <strong>1.3.1</strong>')
assert !html.contains('cdn.jsdelivr.net')
assert !html.contains('__MONACO_BASE__')
assert !html.contains('__MONACO_FAILURE__')
assert html.contains(nativeLoader - '/loader.js')
assert live.monacoWorker('/jira/download/resources/fixture:monaco/vs').contains('importScripts(')
assert live.monacoWorker('/jira/download/resources/fixture:monaco/vs').contains('/base/worker/workerMain.js')
['https://external.invalid/vs', '//external.invalid/vs'].each { String source ->
    try {
        live.monacoWorker(source)
        assert false : 'The worker must not import assets from another origin'
    } catch (IllegalArgumentException expected) {
        assert expected.message == 'Lokale Monaco-Quelle erforderlich.'
    }
}
def workerParams = [getFirst:{ String key -> key == 'action' ? 'monacoWorker' : null }].asType(platform.loadClass('jakarta.ws.rs.core.MultivaluedMap'))
accessor.globalPermissionManager = [hasPermission:{ key,user -> true }]
assert script.routes.dashboardFilterEditor.handler.call(workerParams, '', request).entity == live.monacoWorker()
accessor.globalPermissionManager = [hasPermission:{ key,user -> false }]
assert script.routes.dashboardFilterEditor.handler.call(workerParams, '', request).status == 403
accessor.components.remove(resourceProviderType)
assert live.page('test-token').contains('ScriptRunner-Monaco konnte nicht aufgel')
assert !endpointSource.contains('query.toString()')
assert !endpointSource.contains('errors.errors')
assert endpointSource.contains('getJqlString(filter.query)')
println 'PASS: delivery version 1.3.1 includes the Monaco asset base and worker bootstrap'

// Exercise the shipped dashboard reader. One broken filter must not hide the other
// sources, and shared filters must retain every referring gadget without duplicate reads.
def entity = { Map values -> new Expando(getLong:{ String key -> values[key] as Long }, getString:{ String key -> values[key] as String }) }
Map<Long, Map> preferences = [
    (43710L):[projectOrFilterId:'filter-120'],
    (70511L):[filterId:'120'],
    (43712L):[projectOrFilterId:'project-123'],
    (43713L):[projectOrFilterId:'jql-project = TEST'],
    (44430L):[filterIds:'999, 121, 888'],
    (44431L):[pluginSource:'456', apiToken:'private'],
    (44432L):[filterId:null, filterIds:'   '], (44433L):[:]]
Map<Long, String> descriptors = [(43710L):'piechart-gadget.xml', (70511L):'two-dimensional-stats-gadget.xml',
    (43712L):'piechart-gadget.xml', (43713L):'piechart-gadget.xml', (44430L):'filter-results-gadget.xml',
    (44431L):'custom.xml', (44432L):null, (44433L):null]
accessor.ofBizDelegator = new Expando(findByAnd:{ String name, Map criteria ->
    switch (name) {
        case 'PortalPage': return [entity([pagename:'Charts'])]
        case 'PortletConfiguration': return descriptors.collect { id, descriptor ->
            entity([id:id, gadgetXml:descriptor == null ? null : 'rest/gadgets/' + descriptor,
                portletId:id == 44432L ? 'legacy:chart' : null])
        }
        case 'GadgetUserPreference': return preferences[criteria.portletconfiguration].collect { key, value -> entity([userprefkey:key,userprefvalue:value]) }
        default: throw new IllegalArgumentException(name)
    }
})
List<Long> reads = []
Class managerType = platform.loadClass('com.atlassian.jira.issue.search.SearchRequestManager')
Class filterType = platform.loadClass('com.atlassian.jira.issue.search.SearchRequest')
def filter = filterType.getDeclaredConstructor().newInstance()
filter.name = 'Shared filter'
filter.owner = [getKey: { 'owner' }, getDisplayName: { 'Owner' }].asType(userType)
filter.query = oldQuery
accessor.components[managerType] = [getSearchRequestById:{ Long id ->
    reads.add(id)
    if (id == 999L) throw new IllegalStateException('unreadable')
    if (id == 888L) return null
    filter
}].asType(managerType)
accessor.components[searchType] = [getJqlString:{ query -> 'project = TEST' }].asType(searchType)
Map dashboardData = live.dashboard(10L)
assert dashboardData.status == 200 && dashboardData.gadgets.size() == 8
assert reads == [120L,999L,121L,888L]
assert dashboardData.filters.find { it.id == '120' }.gadgets == ['43710','70511']
assert dashboardData.filters.find { it.id == '999' }.error.contains('IllegalStateException')
assert dashboardData.filters.find { it.id == '121' }.jql == 'project = TEST'
assert dashboardData.filters.find { it.id == '888' }.error
assert dashboardData.gadgets.find { it.id == '43710' }.name == 'Kreisdiagramm'
assert dashboardData.gadgets.find { it.id == '43712' }.projectIds == ['123']
assert dashboardData.gadgets.find { it.id == '43713' }.directJql == ['project = TEST']
Map unknownGadget = dashboardData.gadgets.find { it.id == '44431' }
assert unknownGadget.filterIds.isEmpty() && unknownGadget.note.contains('ungepr')
assert unknownGadget.sourcePreferences.isEmpty()
Map legacyGadget = dashboardData.gadgets.find { it.id == '44432' }
assert legacyGadget.name == 'legacy:chart'
assert legacyGadget.filterIds == [] && legacyGadget.sourcePreferences == [[name:'filterId', value:''], [name:'filterIds', value:'   ']]
assert dashboardData.gadgets.find { it.id == '44433' }.name == 'Unbekanntes Gadget'
assert !groovy.json.JsonOutput.toJson(dashboardData).contains('private')
println 'PASS: chart sources, shared filters, per-filter failures and limited source diagnostics survive the live reader'

// Exercise the registered handlers, including the typed save callbacks, not a copy of the route.
Class paramsType = platform.loadClass('jakarta.ws.rs.core.MultivaluedMap')
Class requestType = platform.loadClass('jakarta.servlet.http.HttpServletRequest')
def queryParams = { Map values -> [getFirst: { String key -> values[key] }].asType(paramsType) }
def logEvents = []
script.binding.setVariable('log', new Expando(
    warn: { String message, Throwable failure -> logEvents << [message, failure.class.simpleName] },
    info: { String message -> logEvents << message }))
def decode = { response -> [status: response.status, body: new JsonSlurper().parseText(response.entity)] }
def get = { Map values -> decode(script.routes.dashboardFilterEditor.handler.call(queryParams(values), '', request)) }
def post = { Map values, String json, String csrf = attributes['dashboardFilterEditor.csrf'],
             String media = 'application/json; charset=UTF-8', boolean sessionExists = true ->
    def req = [getSession: { boolean create -> assert !create; sessionExists ? session : null },
               getHeader: { String name -> assert name == 'X-Dashboard-CSRF'; csrf },
               getContentType: { media }].asType(requestType)
    decode(script.routes.dashboardFilterEditorSave.handler.call(queryParams(values), json, req))
}
accessor.globalPermissionManager = [hasPermission: { key, user ->
    assert key.is(platform.loadClass('com.atlassian.jira.permission.GlobalPermissionKey').ADMINISTER)
    assert user.is(admin)
    true
}]
users.loggedInUser = null
assert get([action:'search']).status == 403
users.loggedInUser = admin
assert script.routes.dashboardFilterEditor.handler.call(params, '', request).entity.contains(attributes['dashboardFilterEditor.csrf'])

def support = checked.loadClass('DashboardFilterSupport')
assert support.html(null) == ''
assert support.html('"\'&<>') == '&quot;&#39;&amp;&lt;&gt;'
def sourceWarnings = support.sources([projectOrFilterId:'project-0', filterIds:'120,9223372036854775808,121'])
assert sourceWarnings.filterIds.toList() == [120L, 121L] && sourceWarnings.projectIds.empty
assert sourceWarnings.warnings == ['Ung\u00fcltige Projektquelle in projectOrFilterId.', 'Ung\u00fcltige Filterreferenz in filterIds.']
assert support.sources([projectOrFilterId:'unexpected']).warnings == ['Datenquelle in projectOrFilterId nicht erkannt.']
assert support.references([projectOrFilterId:'project-120', filterId:'121']) == [121L] as Set

// An empty search must not query Jira; otherwise sort numeric IDs, not text.
assert get([action:'search', q:' ']) == [status:200, body:[dashboards:[]]]
assert get([action:'search']) == [status:200, body:[dashboards:[]]]
def database = accessor.ofBizDelegator
database.findAll = { String name ->
    assert name == 'PortalPage'
    [[id:10L, pagename:'Chart review', username:'bob'], [id:2L, pagename:'CHART status', username:'alice'],
     [id:20L, pagename:null, username:'charlie']].collect(entity)
}
assert get([action:'search', q:' chArt ']).body.dashboards == [
    [id:'2', name:'CHART status', owner:'alice'], [id:'10', name:'Chart review', owner:'bob']]
assert get([action:'search', q:'20']).body.dashboards == [[id:'20', name:null, owner:'charlie']]
assert get([action:'search', q:'q' * 201]) == [status:400, body:[error:'Suchtext zu lang.']]
assert get([action:'unknown']) == [status:400, body:[error:'Unbekannte Aktion.']]
assert get([action:'dashboard', id:'9223372036854775808']).status == 400
def lookup = database.findByAnd
database.findByAnd = { String name, Map criteria ->
    if (name == 'PortalPage' && criteria.id == 11L) return []
    if (name == 'GadgetUserPreference' && criteria.portletconfiguration == 44431L) throw new IllegalStateException('not readable')
    lookup(name, criteria)
}
assert get([action:'dashboard', id:'11']) == [status:404, body:[status:404, error:'Dashboard nicht gefunden.']]
def retrieved = get([action:'dashboard', id:'10'])
assert retrieved.status == 200 && retrieved.body.gadgets.size() == 8
assert retrieved.body.gadgets.find { it.id == '44431' }.note.endsWith('IllegalStateException')
assert retrieved.body.filters.find { it.id == '120' }.gadgets == ['43710','70511']
database.findAll = { String name -> throw new IllegalStateException('backend detail') }
assert get([action:'search', q:'Chart']) == [status:500,
    body:[error:'Dashboard konnte nicht gelesen werden. Serverprotokoll pr\u00fcfen.']]
assert logEvents.pop() == ['Dashboard filter read failed', 'IllegalStateException']

for (String loaderUrl : [null, '/jira/download/resources/vs/editor.main.js', '//cdn.invalid/vs/loader.js']) {
    accessor.components[resourceProviderType] = [getStaticPluginResourceUrl: { key, resource, mode -> loaderUrl }].asType(resourceProviderType)
    assert get([action:'monacoWorker']).status == 500
    assert logEvents.pop() == ['Dashboard filter read failed', 'IllegalStateException']
}

assert post([:], '{}', 'incorrect').status == 403
assert post([:], '{}', null, 'application/json', false).status == 403
assert post([:], '{}', attributes['dashboardFilterEditor.csrf'], 'text/plain').status == 400
assert post([:], '{}', attributes['dashboardFilterEditor.csrf'], null) == [status:400, body:[error:'JSON erforderlich; maximal 100000 Zeichen.']]
assert post([:], '') == [status:400, body:[error:'JSON erforderlich; maximal 100000 Zeichen.']]
assert post([:], ' ').status == 400
assert post([:], 'x' * 100001).status == 400
assert post([:], 'not-json') == [status:400, body:[error:'Ung\u00fcltiges JSON.']]
assert post([:], '[]') == [status:400, body:[error:'JSON-Objekt erforderlich.']]
assert post([action:'validate'], '{"jql":42}').status == 400
assert post([action:'validate'], JsonOutput.toJson([jql:'x' * 32001])) == [status:400, body:[error:'JQL ist zu lang.']]

String originalJql = 'project = OLD'
String changedJql = 'project = NEW AND summary ~ "{literal}"'
def lock = new ReentrantLock()
List<String> lockNames = []
def clusterLock = [tryLock: { lock.tryLock() }, unlock: { lock.unlock() }].asType(platform.loadClass('com.atlassian.beehive.ClusterLock'))
accessor.components[platform.loadClass('com.atlassian.beehive.ClusterLockService')] =
    [getLockForName: { String name -> lockNames << name; clusterLock }].asType(platform.loadClass('com.atlassian.beehive.ClusterLockService'))
List<String> writes = []
List<String> parses = []
boolean missingAtSave = false
boolean failWrite = false
int selectedReads = 0
accessor.components[managerType] = [getSearchRequestById: { Long id ->
    assert lock.heldByCurrentThread
    if (id != 120L) return null
    ++selectedReads == 2 && missingAtSave ? null : filter
}, update: { user, updated ->
    assert lock.heldByCurrentThread && user.is(admin) && updated.is(filter) && updated.query.is(newQuery)
    if (failWrite) throw new IllegalStateException('write failed')
    writes << changedJql
    updated
}].asType(managerType)
accessor.components[searchType] = [getJqlString: { query ->
    if (query.is(oldQuery)) return originalJql
    assert query.is(newQuery)
    changedJql
}, parseQuery: { user, String jql ->
    assert user.is(admin)
    parses << jql
    if (jql == 'throw') throw new IllegalStateException('parser unavailable')
    jql == 'BROKEN' ? parsedQuery(null, parseErrors) : parsedQuery(newQuery, emptyErrors)
}, validateQuery: { user, query ->
    assert user.is(admin) && query.is(newQuery)
    parses.last() == 'project = MISSING' ? queryErrors : emptyErrors
}].asType(searchType)
assert post([action:'validate'], JsonOutput.toJson([jql:changedJql])) == [status:200, body:[valid:true, errors:[]]]
def unavailableValidation = post([action:'validate'], '{"jql":"throw"}')
assert unavailableValidation.status == 500 && unavailableValidation.body.error.startsWith('JQL-Pruefung fehlgeschlagen (IllegalStateException).')
assert logEvents.pop() == ['Dashboard filter request failed', 'IllegalStateException']
assert lockNames.empty && writes.empty

Map input = [dashboardId:'10', filterId:'120', originalJql:originalJql, jql:changedJql]
def save = { Map changes = [:] ->
    selectedReads = 0
    def result = post([:], JsonOutput.toJson(input + changes))
    assert !lock.heldByCurrentThread
    result
}
def holding = new CountDownLatch(1)
def finished = new CountDownLatch(1)
def other = Thread.start {
    lock.lock()
    try { holding.countDown(); assert finished.await(10, TimeUnit.SECONDS) } finally { lock.unlock() }
}
try {
    assert holding.await(10, TimeUnit.SECONDS)
    def busy = save()
    assert busy.status == 409 && busy.body.error.startsWith('Filter wird gerade bearbeitet.')
    assert selectedReads == 0
} finally {
    finished.countDown()
    other.join(10000)
    assert !other.alive && !lock.locked
}

int beforeSave = parses.size()
assert save([dashboardId:'11']).status == 409
assert save([filterId:'999']).status == 409          // referenced, but unreadable
assert save([filterId:'9999']).status == 409         // not on the dashboard
for (Map invalid : [[jql:''], [jql:123], [jql:'x' * 32001], [originalJql:null]]) {
    assert save(invalid) == [status:400, body:[error:'JQL fehlt oder ist zu lang.']]
}
assert save([originalJql:'stale']).status == 409
missingAtSave = true
assert save().status == 404
missingAtSave = false
assert parses.size() == beforeSave && writes.empty && filter.query.is(oldQuery)
def syntaxError = save([jql:'BROKEN'])
assert syntaxError.status == 400 && syntaxError.body.error.contains('Syntax error')
def semanticError = save([jql:'project = MISSING'])
assert semanticError.status == 400 && semanticError.body.error.contains('Unknown project')
assert writes.empty && filter.query.is(oldQuery)

failWrite = true
def failedWrite = save()
assert failedWrite.status == 500 && failedWrite.body.error.startsWith('Speichern fehlgeschlagen.')
assert writes.empty && logEvents.pop() == ['Dashboard filter request failed', 'IllegalStateException']
filter.query = oldQuery                           // reload the persisted query for the next request
failWrite = false
assert save() == [status:200, body:[status:200, jql:changedJql, message:'Filter gespeichert.']]
assert writes == [changedJql] && filter.query.is(newQuery)
assert filter.name == 'Shared filter' && filter.owner.key == 'owner'
assert logEvents == ['Dashboard filter JQL updated: actor=test-admin, dashboard=10, filter=120']
assert lockNames.toSet() == ['dashboardFilterEditor.filter.120', 'dashboardFilterEditor.filter.999', 'dashboardFilterEditor.filter.9999'] as Set
println 'PASS: registered dashboard routes handle read failures, validation and filter updates under the cluster-lock contract'
