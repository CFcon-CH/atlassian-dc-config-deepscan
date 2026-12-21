import org.codehaus.groovy.control.MultipleCompilationErrorsException

// Exercise the gate on the shipped endpoints, its refusal paths and its usage.
File repo = new File(System.getProperty('repoRoot', '.'))
File checker = new File(repo, 'tools/config-overview-typecheck.groovy')
String source = new File(repo, 'dist/confluence/confluenceDCspaceConfig.groovy').getText('UTF-8')

/* Compiled once and run once per call, so the coverage run sees its class
 * once. Returns what the gate printed. */
Script gate = new GroovyShell().parse(checker)
Closure<String> check = { List<String> arguments ->
    StringWriter printed = new StringWriter()
    Binding binding = new Binding(arguments as String[])
    binding.setVariable('out', new PrintWriter(printed))
    gate.setBinding(binding)
    gate.run()
    return printed.toString().trim()
}

for (String endpoint : ['dist/jira/jiraDCprojectConfig.groovy', 'dist/confluence/confluenceDCspaceConfig.groovy']) {
    File shipped = new File(repo, endpoint)
    String printed = check([shipped.path])
    assert printed == 'OVERVIEW TYPECHECK CLEAN  ' + shipped.path : printed
}

File broken = File.createTempFile('overview-typecheck-', '.groovy')
try {
    String original = 'String name = (String) marks.get(0).name'
    assert source.contains(original) : 'Regression injection point missing'
    assert source.contains('byte[] decoded =') : 'Decoder injection point missing'
    broken.setText(source.replace(original, 'Object name = marks.get(0).name')
        .replace('byte[] decoded =', 'def decoded ='), 'UTF-8')
    boolean refused = false
    try {
        check([broken.absolutePath])
    } catch (MultipleCompilationErrorsException error) {
        assert error.message.contains('[Static type checking]') : error.message
        assert error.message.contains('java.lang.String#<init>(java.lang.Object, java.lang.String)') : error.message
        refused = true
    }
    assert refused : 'The gate accepted the original Object-to-String regression'
    String start = 'class Pc {'
    String helper = 'class ConfigOverview {'
    String end = '/* What a remark read'
    String banner = ' * END OF THE '
    assert [start, helper, end, banner].every { source.contains(it) }
    Map<String, String> invalid = [
        'missing dependency start': source.replace(start, 'class RenamedPc {'),
        'missing dependency banner': source.replace(banner, ' * END: '),
        'missing overview class': source.replace(helper, 'class RenamedOverview {'),
        'missing overview end': source.replace(end, '/* Remark read'),
        'end marker after dependency banner': source.replace(end, '/* Remark read') + '\n' + end + ' */',
        'banner with no enclosing comment after the dependency start': start + '\n' + banner + '\n' + helper + '\n' + end
    ]
    invalid.each { String description, String malformed ->
        broken.setText(malformed, 'UTF-8')
        try {
            check([broken.absolutePath])
            assert false : 'Gate accepted ' + description
        } catch (IllegalArgumentException error) {
            assert error.message == 'Configuration helper extraction markers are missing or out of order.' : description
        }
    }
    for (List<String> arguments : [[], [broken.absolutePath, broken.absolutePath]]) {
        boolean usageRefused = false
        try {
            check(arguments)
        } catch (IllegalArgumentException error) {
            assert error.message == 'Usage: config-overview-typecheck.groovy <configuration-endpoint>' : error.message
            usageRefused = true
        }
        assert usageRefused : 'The gate ran on ' + arguments.size() + ' endpoints'
    }
    println 'OVERVIEW TYPECHECK GATE: shipped endpoints clean, regression, missing helpers and bad usage refused'
} finally {
    assert broken.delete() : 'Could not remove temporary regression source'
}
