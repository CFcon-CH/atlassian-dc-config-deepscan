import groovy.transform.TypeChecked
import org.codehaus.groovy.control.CompilationUnit
import org.codehaus.groovy.control.CompilerConfiguration
import org.codehaus.groovy.control.MultipleCompilationErrorsException
import org.codehaus.groovy.control.Phases
import org.codehaus.groovy.control.customizers.ASTTransformationCustomizer

CompilationUnit checker() {
    CompilerConfiguration config = new CompilerConfiguration()
    config.addCompilationCustomizers(new ASTTransformationCustomizer(TypeChecked))
    return new CompilationUnit(config)
}

for (String path : (String[]) binding.getVariable('args')) {
    CompilationUnit unit = checker()
    unit.addSource(new File(path))
    unit.compile(Phases.INSTRUCTION_SELECTION)
    println "TypeChecked: ${path}"
}

Map<String, String> rejected = [
    undeclaredRoute: 'misspelledSpaceInfo(httpMethod: "GET") { q, b -> b }',
    wrongSignature: 'spaceInfo("GET") { q, b -> b }'
]
for (Map.Entry<String, String> invalid : rejected.entrySet()) {
    CompilationUnit unit = checker()
    unit.addSource('InvalidRoute.groovy', '''
        import groovy.transform.BaseScript
        import com.onresolve.scriptrunner.runner.rest.common.CustomEndpointDelegate
        @BaseScript CustomEndpointDelegate endpoint
    ''' + invalid.value)
    try {
        unit.compile(Phases.INSTRUCTION_SELECTION)
        assert false: "Fixture accepted ${invalid.key}"
    } catch (MultipleCompilationErrorsException expected) {
        assert expected.message.contains('[Static type checking]')
        assert expected.message.contains('Cannot find matching method')
        assert expected.message.contains(invalid.value.tokenize('(').first())
    }
    println "TypeChecked negative control: ${invalid.key} refused"
}