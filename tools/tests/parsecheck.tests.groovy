/* tools/parsecheck.groovy: the syntax check CI runs on every endpoint. It
 * compiles to the CONVERSION phase only, so a product class that is not on
 * the classpath is no error, and a syntax error is. */
import org.codehaus.groovy.control.MultipleCompilationErrorsException

File repo = new File(System.getProperty('repoRoot', '.'))
File tool = new File(repo, 'tools/parsecheck.groovy')
int checks = 0
def verify = { boolean condition, String description ->
    assert condition : description
    checks++
}

File dir = File.createTempDir('parsecheck-', '')
File valid = new File(dir, 'endpoint.groovy')
valid.setText([
    'import com.atlassian.jira.component.ComponentAccessor',
    'class Alpha { ComponentAccessor accessor }',
    'class Beta {}',
    'println new Alpha().accessor',
].join('\n'), 'UTF-8')
File broken = new File(dir, 'broken.groovy')
broken.setText('class Broken {\n    void open( {\n}\n', 'UTF-8')

/* Compiled once and run once per input, so the coverage run sees its class
 * once. */
Script script = new GroovyShell().parse(tool)
Closure<String> parse = { File input ->
    StringWriter printed = new StringWriter()
    Binding binding = new Binding([input.path] as String[])
    binding.setVariable('out', new PrintWriter(printed))
    script.setBinding(binding)
    script.run()
    return printed.toString().trim()
}

try {
    String printed = parse(valid)
    verify(printed == 'PARSE OK  ' + valid.path + '  classes=endpoint, Alpha, Beta',
        'the script class and every declared class, an unresolved product type is fine: ' + printed)

    printed = parse(new File(repo, 'tools/executable-lines.groovy'))
    verify(printed.startsWith('PARSE OK  ') && printed.endsWith('classes=executable-lines, ConstantFields, ConstantFields$1, StatementLines'),
        'a real tool parses: ' + printed)

    MultipleCompilationErrorsException refused = null
    try {
        parse(broken)
    } catch (MultipleCompilationErrorsException error) {
        refused = error
    }
    verify(refused != null, 'a syntax error fails the check')
    verify(refused.message.contains(broken.path + ": 2: Unexpected input: '{' @ line 2, column 16."),
        'the error names file, line and column: ' + refused.message)
} finally {
    assert dir.deleteDir() : 'Could not remove ' + dir
}

println "PARSE CHECK TOOL: ${checks} checks PASSED"
