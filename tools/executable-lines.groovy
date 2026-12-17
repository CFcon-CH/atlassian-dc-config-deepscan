/*
 * Prints the line of every statement in a Groovy file, one number per line.
 *
 * tools/config-coverage.mjs needs to know which lines of a generated endpoint
 * the offline suites could have run but did not. The product half of an
 * endpoint is never compiled offline, so JaCoCo cannot name those lines; this
 * reads them off the syntax tree instead. The file is only taken to the
 * CONVERSION phase, which needs no Jira or Confluence class on the classpath.
 *
 * Usage: groovy tools/executable-lines.groovy <file.groovy>
 */
import org.codehaus.groovy.ast.ClassCodeVisitorSupport
import org.codehaus.groovy.ast.ClassNode
import org.codehaus.groovy.ast.stmt.BlockStatement
import org.codehaus.groovy.ast.stmt.Statement
import org.codehaus.groovy.ast.stmt.TryCatchStatement
import org.codehaus.groovy.control.CompilationUnit
import org.codehaus.groovy.control.Phases
import org.codehaus.groovy.control.SourceUnit

class StatementLines extends ClassCodeVisitorSupport {

    final SortedSet<Integer> lines = new TreeSet<Integer>()

    /* Only consulted to report errors, and this visitor reports none. */
    protected SourceUnit getSourceUnit() {
        return null
    }

    /* A block only groups statements and `try {` compiles to nothing of its
     * own; the statements inside carry the lines. A statement the compiler made
     * up carries line -1 and is dropped in `of`. */
    protected void visitStatement(Statement statement) {
        boolean wrapper = statement instanceof BlockStatement || statement instanceof TryCatchStatement
        lines.add(Integer.valueOf(wrapper ? -1 : statement.getLineNumber()))
        super.visitStatement(statement)
    }

    static SortedSet<Integer> of(File file) {
        CompilationUnit unit = new CompilationUnit()
        unit.addSource(file)
        unit.compile(Phases.CONVERSION)
        StatementLines visitor = new StatementLines()
        for (ClassNode node : unit.getAST().getClasses()) {
            visitor.visitClass(node)
        }
        return visitor.lines.tailSet(Integer.valueOf(1))
    }
}

if (args.length != 1) {
    throw new IllegalArgumentException('usage: executable-lines.groovy <file.groovy>')
}
for (Integer line : StatementLines.of(new File(args[0]))) {
    println line
}
