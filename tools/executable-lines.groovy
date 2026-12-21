/*
 * Prints the executable lines of a Groovy file, one per line, in order.
 *
 * tools/config-coverage.mjs needs to know which lines of a generated endpoint
 * the offline suites could have run but did not. The product half of an
 * endpoint is never compiled offline, so JaCoCo cannot name those lines; this
 * reads them off the syntax tree instead. The file is only taken to the
 * CONVERSION phase, which needs no Jira or Confluence class on the classpath.
 *
 * A line is printed as
 *   <line>                         the line starts a statement
 *   <line> <kind> <class> [<names>|field=<name>] a field initialiser that
 *                                  runs code; <class> is JaCoCo's name for its
 *                                  class, with '/'
 * Groovy does not give every initialiser a line in the bytecode, so the
 * coverage report falls back to what shows the initialiser ran, by <kind>:
 *   static    the class initialiser ran
 *   instance  a constructor ran; the class declares one
 *   object    a method of the class ran that is not one of the static methods
 *             <names> (comma-separated): the class declares no constructor,
 *             and JaCoCo leaves out the one Groovy generates for it, but a
 *             method that runs on an instance shows the instance was made.
 *             A class with fields only has no such method; its initialisers
 *             are reported as not covered, as nothing shows they ran.
 * An initialiser that is a plain constant runs no code of its own and is not
 * printed.
 *
 * Usage: groovy tools/executable-lines.groovy <file.groovy>
 */
import org.codehaus.groovy.ast.ClassCodeVisitorSupport
import org.codehaus.groovy.ast.ClassNode
import org.codehaus.groovy.ast.FieldNode
import org.codehaus.groovy.ast.MethodNode
import org.codehaus.groovy.ast.expr.ConstantExpression
import org.codehaus.groovy.ast.expr.Expression
import org.codehaus.groovy.ast.stmt.BlockStatement
import org.codehaus.groovy.ast.stmt.Statement
import org.codehaus.groovy.ast.stmt.TryCatchStatement
import org.codehaus.groovy.control.CompilationUnit
import org.codehaus.groovy.control.Phases
import org.codehaus.groovy.control.SourceUnit
import groovy.transform.CompileStatic
import groovyjarjarasm.asm.ClassReader
import groovyjarjarasm.asm.ClassVisitor
import groovyjarjarasm.asm.FieldVisitor
import groovyjarjarasm.asm.MethodVisitor
import groovyjarjarasm.asm.Opcodes

@CompileStatic
class ConstantFields extends ClassVisitor {
    private final String owner
    private final Collection<String> fields

    ConstantFields(String owner, Collection<String> fields) {
        super(Opcodes.ASM9)
        this.owner = owner
        this.fields = fields
    }

    @Override
    FieldVisitor visitField(int access, String name, String descriptor, String signature, Object value) {
        int required = Opcodes.ACC_STATIC | Opcodes.ACC_FINAL
        if (value != null && (access & required) == required) fields.add(owner + ' ' + name)
        return null
    }

    @Override
    MethodVisitor visitMethod(int access, String name, String descriptor, String signature, String[] exceptions) {
        String declaring = owner
        Collection<String> candidates = fields
        return new MethodVisitor(Opcodes.ASM9) {
            @Override
            void visitFieldInsn(int opcode, String type, String field, String desc) {
                if (opcode == Opcodes.PUTSTATIC && type == declaring) candidates.remove(type + ' ' + field)
            }
        }
    }

    static Collection<String> of(File directory) {
        if (!directory.isDirectory()) throw new IllegalArgumentException('Not a class directory: ' + directory)
        SortedSet<String> result = new TreeSet<String>()
        directory.eachFileRecurse { File file ->
            if (file.name.endsWith('.class')) {
                ClassReader reader = new ClassReader(file.bytes)
                reader.accept(new ConstantFields(reader.className, result), ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES)
            }
        }
        return result
    }
}

class StatementLines extends ClassCodeVisitorSupport {

    /* line -> what to print for it; a statement wins over an initialiser. */
    final SortedMap<Integer, String> lines = new TreeMap<Integer, String>()

    /* Only consulted to report errors, and this visitor reports none. */
    protected SourceUnit getSourceUnit() {
        return null
    }

    /* A block only groups statements and `try {` compiles to nothing of its
     * own; the statements inside carry the lines. A statement the compiler made
     * up carries line -1 and is dropped in `of`. */
    protected void visitStatement(Statement statement) {
        boolean wrapper = statement instanceof BlockStatement || statement instanceof TryCatchStatement
        Integer line = Integer.valueOf(wrapper ? -1 : statement.getLineNumber())
        lines.put(line, line.toString())
        super.visitStatement(statement)
    }

    /* The initialiser of a field or property, which the compiler moves into
     * the class initialiser (static) or every constructor (instance). */
    void visitField(FieldNode field) {
        Expression initial = field.getInitialExpression()
        if (initial != null && !(initial instanceof ConstantExpression)) {
            Integer line = Integer.valueOf(initial.getLineNumber())
            ClassNode owner = field.getOwner()
            List<String> parts = [line.toString(), kind(field, owner), owner.getName().replace('.', '/')]
            List<String> statics = owner.getMethods().findAll { MethodNode method -> method.isStatic() }
                .collect { MethodNode method -> method.getName() }.unique().sort()
            if (parts[1] == 'object' && !statics.isEmpty()) parts << statics.join(',')
            if (parts[1] == 'static' && field.isFinal()) parts << ('field=' + field.getName())
            String prior = lines.putIfAbsent(line, parts.join(' '))
            if (prior?.contains(' field=')) {
                // More than one initializer shares the source line. Proof for
                // only one field is not sufficient to drop that line.
                lines.put(line, prior.substring(0, prior.indexOf(' field=')))
            }
        }
        super.visitField(field)
    }

    private static String kind(FieldNode field, ClassNode owner) {
        if (field.isStatic()) return 'static'
        owner.getDeclaredConstructors().isEmpty() ? 'object' : 'instance'
    }

    static Collection<String> of(File file) {
        CompilationUnit unit = new CompilationUnit()
        unit.addSource(file)
        unit.compile(Phases.CONVERSION)
        StatementLines visitor = new StatementLines()
        Iterator<ClassNode> nodeCursor = unit.getAST().getClasses().iterator()
        while (nodeCursor.hasNext()) {
            ClassNode node = nodeCursor.next()
            visitor.visitClass(node)
        }
        return visitor.lines.tailMap(Integer.valueOf(1)).values()
    }
}

if (args.length == 2 && args[0] == '--constants') {
    Iterator<String> fields = ConstantFields.of(new File(args[1])).iterator()
    while (fields.hasNext()) println fields.next()
    return
}
if (args.length != 1) {
    throw new IllegalArgumentException('usage: executable-lines.groovy <file.groovy>')
}
Iterator<String> lines = StatementLines.of(new File(args[0])).iterator()
while (lines.hasNext()) println lines.next()
