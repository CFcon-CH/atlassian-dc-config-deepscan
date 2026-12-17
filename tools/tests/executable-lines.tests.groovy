/* tools/executable-lines.groovy: the statement lines of a Groovy file, which
 * tools/config-coverage.mjs reports as lines to cover where no suite runs. */
File repo = new File(System.getProperty('repoRoot', '.'))
File tool = new File(repo, 'tools/executable-lines.groovy')
int checks = 0
def verify = { boolean condition, String description ->
    assert condition : description
    checks++
}

File sample = File.createTempFile('executable-lines-', '.groovy')
sample.deleteOnExit()
sample.setText([
    'import com.atlassian.jira.component.ComponentAccessor',   // 1: an import is no statement
    '',                                                        // 2
    'class Sample {',                                          // 3
    '    static int field = 1',                                // 4: a field initialiser is not a statement here
    '    static int twice(int value) {',                       // 5
    '        int doubled = value * 2',                         // 6
    '        try {',                                           // 7: try compiles to nothing of its own
    '            doubled += 1',                                // 8
    '        } catch (Exception ignored) {',                   // 9: the catch stores the exception
    '            return 0',                                    // 10
    '        }',                                               // 11
    '        return doubled',                                  // 12
    '    }',                                                   // 13
    '}',                                                       // 14
    '',                                                        // 15
    'def closure = { String name ->',                          // 16: a script statement
    '    println ComponentAccessor.getName()',                 // 17: unresolved product types are fine
    '}',                                                       // 18
].join('\n'), 'UTF-8')

/* Compiled once and run twice, so its classes exist once: the coverage run
 * cannot report a class that was defined twice under one name. */
Script script = new GroovyShell().parse(tool)
StringWriter printed = new StringWriter()
Binding binding = new Binding([sample.getPath()] as String[])
binding.setVariable('out', new PrintWriter(printed))
script.setBinding(binding)
script.run()
List<Integer> lines = printed.toString().readLines().collect { Integer.valueOf(it.trim()) }
verify(lines == [6, 8, 9, 10, 12, 16, 17], 'every statement line once, in order, and nothing else: ' + lines)

Object visitor = script.getClass().getClassLoader().loadClass('StatementLines').getDeclaredConstructor().newInstance()
verify(visitor.getSourceUnit() == null, 'the visitor has no source unit to report errors against')

boolean refused = false
try {
    script.setBinding(new Binding([] as String[]))
    script.run()
} catch (IllegalArgumentException expected) {
    refused = expected.getMessage().startsWith('usage: executable-lines.groovy')
}
verify(refused, 'a call without exactly one file is refused with the usage')

println "executable-lines: ${checks} checks OK"
