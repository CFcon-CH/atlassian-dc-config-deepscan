/* JaCoCo XML has counts but no identity for the individual outcomes. Extract
 * the outcomes from the same JaCoCo 0.8.13 instruction analysis and filters.
 * This adapter intentionally fails if that pinned internal API changes. */
import groovy.json.JsonOutput
import groovy.transform.CompileStatic
import org.jacoco.cli.internal.asm.ClassReader
import org.jacoco.cli.internal.asm.Label
import org.jacoco.cli.internal.asm.MethodVisitor
import org.jacoco.cli.internal.asm.Handle
import org.jacoco.cli.internal.asm.Type
import org.jacoco.cli.internal.asm.tree.AbstractInsnNode
import org.jacoco.cli.internal.asm.tree.FieldInsnNode
import org.jacoco.cli.internal.asm.tree.IincInsnNode
import org.jacoco.cli.internal.asm.tree.InsnNode
import org.jacoco.cli.internal.asm.tree.IntInsnNode
import org.jacoco.cli.internal.asm.tree.InvokeDynamicInsnNode
import org.jacoco.cli.internal.asm.tree.JumpInsnNode
import org.jacoco.cli.internal.asm.tree.LabelNode
import org.jacoco.cli.internal.asm.tree.LdcInsnNode
import org.jacoco.cli.internal.asm.tree.LookupSwitchInsnNode
import org.jacoco.cli.internal.asm.tree.MethodInsnNode
import org.jacoco.cli.internal.asm.tree.MethodNode
import org.jacoco.cli.internal.asm.tree.MultiANewArrayInsnNode
import org.jacoco.cli.internal.asm.tree.TableSwitchInsnNode
import org.jacoco.cli.internal.asm.tree.TryCatchBlockNode
import org.jacoco.cli.internal.asm.tree.TypeInsnNode
import org.jacoco.cli.internal.asm.tree.VarInsnNode
import org.jacoco.cli.internal.core.data.ExecutionData
import org.jacoco.cli.internal.core.data.ExecutionDataStore
import org.jacoco.cli.internal.core.internal.analysis.ClassAnalyzer
import org.jacoco.cli.internal.core.internal.analysis.ClassCoverageImpl
import org.jacoco.cli.internal.core.internal.analysis.Instruction
import org.jacoco.cli.internal.core.internal.analysis.MethodAnalyzer
import org.jacoco.cli.internal.core.internal.analysis.MethodCoverageImpl
import org.jacoco.cli.internal.core.internal.analysis.StringPool
import org.jacoco.cli.internal.core.internal.analysis.filter.Filters
import org.jacoco.cli.internal.core.internal.analysis.filter.IFilterOutput
import org.jacoco.cli.internal.core.internal.data.CRC64
import org.jacoco.cli.internal.core.internal.flow.ClassProbesAdapter
import org.jacoco.cli.internal.core.internal.flow.IFrame
import org.jacoco.cli.internal.core.internal.flow.MethodProbesVisitor
import org.jacoco.cli.internal.core.tools.ExecFileLoader

import java.lang.reflect.Constructor
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

@CompileStatic
class MethodShape {
    private final boolean macroFixture

    MethodShape(String source) { macroFixture = source == 'userMacroDeepScan.groovy' }

    String symbol(String name) {
        // The standalone Doctor bundle strips the modules' package; Groovy
        // also renumbers closure classes when composing standalone endpoints.
        String result = name.replace('structuredoctor/', '').replaceAll(/_closure\d+/, '_closure')
        if (!macroFixture) return result
        // The existing product-free macro cut declares these specific imports
        // as local fixtures. Do not normalize other product types by basename.
        return result.replace('com/atlassian/confluence/renderer/UserMacroConfig', 'UserMacroConfig')
            .replace('com/atlassian/confluence/macro/browser/beans/MacroParameter', 'MacroParameter')
            .replace('com/atlassian/sal/api/component/ComponentLocator', 'ComponentLocator')
            .replace('com/atlassian/sal/api/pluginsettings/PluginSettings', 'PluginSettings')
    }

    String of(MethodNode method, List<AbstractInsnNode> code) {
        Map<LabelNode, Integer> targets = new IdentityHashMap<LabelNode, Integer>()
        int offset = 0
        for (AbstractInsnNode node = method.instructions.first; node != null; node = node.next) {
            if (node instanceof LabelNode) targets.put((LabelNode) node, offset)
            if (node.opcode >= 0) offset++
        }
        List<Object> graph = new ArrayList<Object>()
        Iterator<AbstractInsnNode> operations = code.iterator()
        while (operations.hasNext()) {
            AbstractInsnNode node = operations.next()
            graph.add([node.opcode, operands(node, targets)])
        }
        Iterator<TryCatchBlockNode> handlers = method.tryCatchBlocks.iterator()
        while (handlers.hasNext()) {
            TryCatchBlockNode block = handlers.next()
            graph.add([targets.get(block.start), targets.get(block.end), targets.get(block.handler), block.type == null ? null : symbol(block.type)])
        }
        byte[] bytes = JsonOutput.toJson(graph).getBytes(StandardCharsets.UTF_8)
        return MessageDigest.getInstance('SHA-256').digest(bytes).encodeHex().toString()
    }

    private Object constant(Object value) {
        if (value instanceof Handle) {
            Handle handle = (Handle) value
            return [handle.tag, symbol(handle.owner), handle.name, symbol(handle.desc), handle.isInterface()]
        }
        if (value instanceof Type) return ['type', symbol(((Type) value).descriptor)]
        if (value instanceof Number || value instanceof String) return [value.getClass().name, value.toString()]
        throw new IllegalStateException('Unsupported bytecode constant: ' + value)
    }

    private Object operands(AbstractInsnNode n, Map<LabelNode, Integer> targets) {
        if (n instanceof InsnNode) return null
        if (n instanceof IntInsnNode) return n.operand
        if (n instanceof VarInsnNode) return n.var
        if (n instanceof IincInsnNode) return [n.var, n.incr]
        if (n instanceof JumpInsnNode) return targets.get(n.label)
        if (n instanceof LdcInsnNode) return constant(n.cst)
        if (n instanceof TypeInsnNode) return symbol(n.desc)
        if (n instanceof FieldInsnNode) return [symbol(n.owner), n.name, symbol(n.desc)]
        if (n instanceof MethodInsnNode) return [symbol(n.owner), n.name, symbol(n.desc), n.itf]
        if (n instanceof MultiANewArrayInsnNode) return [symbol(n.desc), n.dims]
        if (n instanceof InvokeDynamicInsnNode) {
            return [n.name, symbol(n.desc), constant(n.bsm), n.bsmArgs.collect { Object arg -> constant(arg) }]
        }
        if (n instanceof LookupSwitchInsnNode) return [n.keys, targets.get(n.dflt), n.labels.collect { LabelNode label -> targets.get(label) }]
        if (n instanceof TableSwitchInsnNode) return [n.min, n.max, targets.get(n.dflt), n.labels.collect { LabelNode label -> targets.get(label) }]
        throw new IllegalStateException('Unsupported bytecode instruction: ' + n.getClass().name)
    }
}

@CompileStatic
class SlotAnalyzer extends ClassAnalyzer {
    private static final String PREFIX = 'org.jacoco.cli.internal.core.internal.analysis.'
    private static final Class<?> BUILDER = Class.forName(PREFIX + 'InstructionsBuilder')
    private static final Class<?> CALCULATOR = Class.forName(PREFIX + 'MethodCoverageCalculator')
    private static final Constructor<?> BUILD = open(BUILDER.getDeclaredConstructor(boolean[].class))
    private static final Constructor<?> CALCULATE_FROM = open(CALCULATOR.getDeclaredConstructor(Map))
    private static final Constructor<MethodAnalyzer> ANALYZE = open(MethodAnalyzer.getDeclaredConstructor(BUILDER))
    private static final Method INSTRUCTIONS = open(BUILDER.getDeclaredMethod('getInstructions'))
    private static final Method CALCULATE = open(CALCULATOR.getDeclaredMethod('calculate', MethodCoverageImpl))
    private static final Field IGNORED = open(CALCULATOR.getDeclaredField('ignored'))
    private static final Field HITS = open(Instruction.getDeclaredField('coveredBranches'))

    private final List<Map<String, Object>> rows
    private final boolean[] probes

    private static <T extends java.lang.reflect.AccessibleObject> T open(T member) {
        member.setAccessible(true)
        return member
    }

    SlotAnalyzer(String name, long id, boolean[] probes, List<Map<String, Object>> rows) {
        super(new ClassCoverageImpl(name, id, false), probes, new StringPool())
        this.probes = probes
        this.rows = rows
    }

    @Override
    MethodProbesVisitor visitMethod(int access, String name, String desc, String signature, String[] exceptions) {
        Object builder = BUILD.newInstance((Object) probes)
        MethodAnalyzer analyzer = ANALYZE.newInstance(builder)
        SlotAnalyzer owner = this
        return new MethodProbesVisitor(analyzer) {
            @Override
            void visitProbe(int id) { analyzer.visitProbe(id) }

            @Override
            void visitInsnWithProbe(int opcode, int id) { analyzer.visitInsnWithProbe(opcode, id) }

            @Override
            void visitJumpInsnWithProbe(int opcode, Label label, int id, IFrame frame) {
                analyzer.visitJumpInsnWithProbe(opcode, label, id, frame)
            }

            @Override
            void visitTableSwitchInsnWithProbes(int min, int max, Label fallback, Label[] labels, IFrame frame) {
                analyzer.visitTableSwitchInsnWithProbes(min, max, fallback, labels, frame)
            }

            @Override
            void visitLookupSwitchInsnWithProbes(Label fallback, int[] keys, Label[] labels, IFrame frame) {
                analyzer.visitLookupSwitchInsnWithProbes(fallback, keys, labels, frame)
            }

            @Override
            void accept(MethodNode method, MethodVisitor target) {
                analyzer.accept(method, target)
                owner.record(builder, method)
            }
        }
    }

    void record(Object builder, MethodNode method) {
        Map<AbstractInsnNode, Instruction> instructions = (Map<AbstractInsnNode, Instruction>) INSTRUCTIONS.invoke(builder)
        Object calculator = CALCULATE_FROM.newInstance(instructions)
        Filters.all().filter(method, this, (IFilterOutput) calculator)
        CALCULATE.invoke(calculator, new MethodCoverageImpl(method.name, method.desc, method.signature))
        Set<AbstractInsnNode> ignored = (Set<AbstractInsnNode>) IGNORED.get(calculator)
        List<AbstractInsnNode> code = method.instructions.toArray().findAll { AbstractInsnNode node -> node.opcode >= 0 }
        def identity = new MethodShape(sourceFileName)
        String shape = null
        for (int index = 0; index < code.size(); index++) {
            AbstractInsnNode node = code[index]
            if (ignored.contains(node)) continue
            // MethodAnalyzer records every opcode. Never silently lose one if the API changes.
            Instruction instruction = Objects.requireNonNull(instructions.get(node), 'Unmapped bytecode instruction')
            int total = instruction.branchCounter.totalCount
            if (total == 0) continue
            if (sourceFileName == null || instruction.line < 1) {
                throw new IllegalStateException("${className}.${method.name}: branch without source line")
            }
            BitSet hits = (BitSet) HITS.get(instruction)
            List<Boolean> slots = new ArrayList<Boolean>()
            for (int slot = 0; slot < total; slot++) slots.add(hits.get(slot))
            // JaCoCo 0.8.13 derives coveredCount from this very BitSet's cardinality.
            // Its set bits must still fit the reported number of slots.
            if (hits.length() > total) {
                throw new IllegalStateException("${className}.${method.name}: inconsistent branch slot inventory")
            }
            if (shape == null) shape = identity.of(method, code)
            rows.add([source: sourceFileName, owner: className, method: identity.symbol(method.name + method.desc),
                      shape: shape, instruction: index, line: instruction.line, hits: slots] as Map<String, Object>)
        }
    }

    static List<Map<String, Object>> of(File classes, ExecutionDataStore data) {
        if (!classes.isDirectory()) throw new IllegalArgumentException('Not a class directory: ' + classes)
        List<Map<String, Object>> rows = new ArrayList<Map<String, Object>>()
        Set<String> inventory = new HashSet<String>()
        classes.eachFileRecurse { File file ->
            if (!file.name.endsWith('.class')) return
            byte[] bytes = file.bytes
            ClassReader reader = new ClassReader(bytes)
            long id = CRC64.classId(bytes)
            String name = reader.className
            if (!inventory.add(name)) throw new IllegalStateException('Duplicate reference class: ' + name)
            if (data.contents.any { ExecutionData entry -> entry.name == name && entry.id != id }) {
                throw new IllegalStateException('Class ID mismatch: ' + name)
            }
            ExecutionData entry = data.get(id)
            if (entry != null && entry.name != name) throw new IllegalStateException('Class name mismatch: ' + name)
            def analyzer = new SlotAnalyzer(name, id, entry?.probes, rows)
            reader.accept(new ClassProbesAdapter(analyzer, false), ClassReader.EXPAND_FRAMES)
        }
        if (inventory.isEmpty()) throw new IllegalStateException('No reference classes: ' + classes)
        return rows
    }
}

if (args.length < 2) throw new IllegalArgumentException('usage: branch-outcomes.groovy <classes> <run.exec>...')
def probes = new ExecFileLoader()
for (int i = 1; i < args.length; i++) probes.load(new File(args[i]))
println JsonOutput.toJson(SlotAnalyzer.of(new File(args[0]), probes.executionDataStore))
