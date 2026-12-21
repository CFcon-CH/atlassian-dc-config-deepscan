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
    '        static final Map<String, Integer> M = [a: 1]',    // 20: named by its JaCoCo class name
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
verify(lines == ['6', '8', '9', '10', '12', '15 static sample/Sample field=TOKEN', '16 object sample/Sample twice', '18',
                 '20 static sample/Sample$Inner field=M', '24', '25', '28 instance sample/Built'],
    'every statement and initialiser line once, in order, and nothing else: ' + lines)

Object visitor = script.getClass().getClassLoader().loadClass('StatementLines').getDeclaredConstructor().newInstance()
verify(visitor.getSourceUnit() == null, 'the visitor has no source unit to report errors against')

File classes = java.nio.file.Files.createTempDirectory('constant-fields-').toFile()
try {
    def config = new org.codehaus.groovy.control.CompilerConfiguration()
    config.setTargetDirectory(classes)
    def compiler = new org.codehaus.groovy.control.CompilationUnit(config)
    compiler.addSource('Fields.groovy', '''class Fields {
        static final String FOLDED = 'one' + 'two'
        static final String RUNTIME = System.lineSeparator()
        static String MUTABLE = 'three'
        public static int COUNTER
    }''')
    compiler.compile()
    // A ConstantValue alone is not proof: the JVM allows a subsequent
    // write to the same final field in <clinit>.
    def asm = groovyjarjarasm.asm.Opcodes
    def writer = new groovyjarjarasm.asm.ClassWriter(0)
    writer.visit(asm.V1_8, asm.ACC_PUBLIC, 'Assigned', null, 'java/lang/Object', null)
    writer.visitField(asm.ACC_STATIC | asm.ACC_FINAL, 'BOTH', 'I', null, 1).visitEnd()
    // JVM class producers can provide an initial ConstantValue for a mutable
    // static field. It is not proof that references to the field are constants.
    writer.visitField(asm.ACC_PUBLIC | asm.ACC_STATIC, 'MUTABLE', 'I', null, 3).visitEnd()
    writer.visitField(asm.ACC_STATIC | asm.ACC_FINAL, 'COUNTER', 'I', null, 1).visitEnd()
    def init = writer.visitMethod(asm.ACC_STATIC, '<clinit>', '()V', null, null)
    init.visitCode()
    init.visitInsn(asm.ICONST_2)
    init.visitFieldInsn(asm.PUTSTATIC, 'Assigned', 'BOTH', 'I')
    // An assignment to another class does not disqualify a local constant with the same name.
    init.visitInsn(asm.ICONST_1)
    init.visitFieldInsn(asm.PUTSTATIC, 'Fields', 'COUNTER', 'I')
    init.visitInsn(asm.RETURN)
    init.visitMaxs(1, 0)
    init.visitEnd()
    writer.visitEnd()
    new File(classes, 'Assigned.class').bytes = writer.toByteArray()
    new File(classes, 'README.txt').text = 'Compiler output can coexist with resources.'
    printed.getBuffer().setLength(0)
    binding.setVariable('args', ['--constants', classes.getPath()] as String[])
    script.run()
    verify(printed.toString().readLines() == ['Assigned COUNTER', 'Fields FOLDED'],
        'only folded final fields without a runtime write by their owner are reported')
    File missing = new File(classes, 'missing')
    binding.setVariable('args', ['--constants', missing.path] as String[])
    try {
        script.run()
        assert false : 'An unavailable class root must not be treated as an empty inventory'
    } catch (IllegalArgumentException error) {
        verify(error.message == 'Not a class directory: ' + missing, 'a missing output directory is named')
    }

    sample.setText('''class Compact {
    static final String FOLDED = 'one' + 'two'; static final String RUNTIME = System.lineSeparator()
    static List shared = []
    List entries = []
    Object unused
}''', 'UTF-8')
    printed.getBuffer().setLength(0)
    binding.setVariable('args', [sample.path] as String[])
    script.run()
    verify(printed.toString().readLines() == ['2 static Compact', '3 static Compact', '4 object Compact'],
        'a folded field cannot suppress a runtime initializer on the same line')
} finally {
    classes.deleteDir()
}

for (List<String> args : [[], ['--unknown', sample.path]]) {
    try {
        script.setBinding(new Binding(args as String[]))
        script.run()
        assert false : 'An unsupported command must not produce an executable-line report'
    } catch (IllegalArgumentException expected) {
        verify(expected.message == 'usage: executable-lines.groovy <file.groovy>', 'unsupported invocation returns usage')
    }
}

println "executable-lines: ${checks} checks OK"
