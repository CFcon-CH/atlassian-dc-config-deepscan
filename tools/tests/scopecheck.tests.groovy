/* tools/scopecheck.groovy: semantic analysis of an endpoint without the
 * platform classpath. An unresolved product class is expected; any other
 * error, above all a closure parameter that shadows a variable, fails it. */
File repo = new File(System.getProperty('repoRoot', '.'))
File tool = new File(repo, 'tools/scopecheck.groovy')
int checks = 0
def verify = { boolean condition, String description ->
    assert condition : description
    checks++
}

File dir = File.createTempDir('scopecheck-', '')
File clean = new File(dir, 'clean.groovy')
clean.setText([
    'import com.atlassian.jira.component.ComponentAccessor',
    'class Alpha { ComponentAccessor accessor }',
    'def run = { Map queryParams, String body -> body.size() + queryParams.size() }',
    'println run([:], ComponentAccessor.name)',
].join('\n'), 'UTF-8')
File resolved = new File(dir, 'resolved.groovy')
resolved.setText('def run = { Map queryParams, String body -> body * queryParams.size() }\nprintln run([a: 1], "x")\n', 'UTF-8')
File shadow = new File(dir, 'shadow.groovy')
shadow.setText([
    'import com.atlassian.confluence.spaces.SpaceManager',
    'def endpoint = { Map queryParams, String body ->',
    '    [1].collect { String body -> body }',
    '}',
    'int count = 1',
    'def again = { int count -> count }',
].join('\n'), 'UTF-8')
File broken = new File(dir, 'broken.groovy')
broken.setText('class Broken {\n    void open( {\n}\n', 'UTF-8')

/* Compiled once and run once per call, so the coverage run sees its classes
 * once. Returns what it printed, or the exception it threw. */
Script script = new GroovyShell().parse(tool)
Closure<List<Object>> check = { List<String> paths ->
    StringWriter printed = new StringWriter()
    Binding binding = new Binding(paths as String[])
    binding.setVariable('out', new PrintWriter(printed))
    script.setBinding(binding)
    Exception thrown = null
    try {
        script.run()
    } catch (Exception problem) {
        thrown = problem
    }
    return [printed.toString().readLines(), thrown] as List<Object>
}

try {
    List<Object> result = check([clean.path])
    verify(result[0] == ['SCOPE OK  ' + clean.path], 'an unresolved product class is no scope error: ' + result[0])
    verify(result[1] == null, 'a clean script passes: ' + result[1])

    result = check([resolved.path])
    verify(result[0] == ['SCOPE OK  ' + resolved.path], 'a script without a compiler message passes: ' + result[0])
    verify(result[1] == null, 'a script without a compiler message passes: ' + result[1])

    result = check([shadow.path])
    verify(result[0] == ['SCOPE ERRORS  ' + shadow.path,
                         '  The current parameter list already contains a parameter of the name body',
                         '  The current parameter list already contains a parameter of the name count'],
        'every shadowing parameter is named, the unresolved import is not: ' + result[0])
    verify(result[1] instanceof IllegalStateException, 'a scope error fails the check: ' + result[1])
    verify(((Exception) result[1]).message == 'Scope check failed: 2 error(s), listed above', String.valueOf(result[1]))

    result = check([clean.path, broken.path, shadow.path])
    verify(result[0] == ['SCOPE OK  ' + clean.path,
                         'SCOPE ERRORS  ' + broken.path,
                         "  Unexpected input: '{' @ line 2, column 16.",
                         'SCOPE ERRORS  ' + shadow.path,
                         '  The current parameter list already contains a parameter of the name body',
                         '  The current parameter list already contains a parameter of the name count'],
        'every script is checked and a syntax error is reported by its first line: ' + result[0])
    verify(((Exception) result[1]).message == 'Scope check failed: 3 error(s), listed above', String.valueOf(result[1]))

    File missing = new File(dir, 'removed.groovy')
    result = check([missing.path, resolved.path])
    verify(result[0].first() == 'SCOPE ERRORS  ' + missing.path && result[0].last() == 'SCOPE OK  ' + resolved.path,
        'a missing input fails without hiding subsequent results: ' + result[0])
    verify(result[1] instanceof IllegalStateException && result[1].message == 'Scope check failed: 1 error(s), listed above',
        'an unreadable source is not mistaken for an unresolved import')

    result = check([])
    verify(result[0] == [], 'nothing is checked without a script')
    verify(result[1] instanceof IllegalArgumentException, 'no script is a usage error: ' + result[1])
    verify(((Exception) result[1]).message == 'Usage: scopecheck.groovy <script> [<script> ...]', String.valueOf(result[1]))
} finally {
    assert dir.deleteDir() : 'Could not remove ' + dir
}

println "SCOPE CHECK TOOL: ${checks} checks PASSED"
