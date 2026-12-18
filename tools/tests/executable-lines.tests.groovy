/* tools/executable-lines.groovy: the executable lines of a Groovy file, which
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
    'package sample',                                          // 1
    'import com.atlassian.jira.component.ComponentAccessor',   // 2: an import is no statement
    'class Sample {',                                          // 3
    '    static int field = 1',                                // 4: a constant runs no code of its own
    '    static int twice(int value) {',                       // 5
    '        int doubled = value * 2',                         // 6
    '        try {',                                           // 7: try compiles to nothing of its own
    '            doubled += 1',                                // 8
    '        } catch (Exception ignored) {',                   // 9: the catch stores the exception
    '            return 0',                                    // 10
    '        }',                                               // 11
    '        return doubled',                                  // 12
    '    }',                                                   // 13
    '    static final java.util.regex.Pattern TOKEN =',        // 14
    '        java.util.regex.Pattern.compile("[a-z]+")',       // 15: a static initialiser runs in <clinit>
    '    List<String> names = [\'a\', \'b\']',                 // 16: no constructor declared: any method but the static twice shows it ran
    '    String label = "x"',                                  // 17: a constant
    '    Closure<Integer> one = { -> 1 }',                     // 18: the closure body is the statement
    '    static class Inner {',                                // 19
    '        static Map<String, Integer> M = [a: 1]',          // 20: named by its JaCoCo class name
    '    }',                                                   // 21
    '}',                                                       // 22
    '',                                                        // 23
    'def closure = { String name ->',                          // 24: a script statement
    '    println ComponentAccessor.getName()',                 // 25: unresolved product types are fine
    '}',                                                       // 26
    'class Built {',                                           // 27
    '    List<String> items = new ArrayList<String>()',        // 28: its class declares a constructor
    '    Built() {',                                           // 29
    '    }',                                                   // 30
    '}',                                                       // 31
].join('\n'), 'UTF-8')

/* Compiled once and run twice, so its classes exist once: the coverage run
 * cannot report a class that was defined twice under one name. */
Script script = new GroovyShell().parse(tool)
StringWriter printed = new StringWriter()
Binding binding = new Binding([sample.getPath()] as String[])
binding.setVariable('out', new PrintWriter(printed))
script.setBinding(binding)
script.run()
List<String> lines = printed.toString().readLines()*.trim()
verify(lines == ['6', '8', '9', '10', '12', '15 static sample/Sample', '16 object sample/Sample twice', '18',
                 '20 static sample/Sample$Inner', '24', '25', '28 instance sample/Built'],
    'every statement and initialiser line once, in order, and nothing else: ' + lines)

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
