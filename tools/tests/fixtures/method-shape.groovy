import org.jacoco.cli.internal.asm.ConstantDynamic
import org.jacoco.cli.internal.asm.Handle
import org.jacoco.cli.internal.asm.Opcodes
import org.jacoco.cli.internal.asm.tree.*

def shape = new MethodShape('Sample.java')
def method = new MethodNode(Opcodes.ACC_STATIC, 'value', '()Ljava/lang/Object;', null, null)
def label = new LabelNode()
method.instructions.add(label)
def load = new LdcInsnNode('name')
method.instructions.add(load)
def exit = new InsnNode(Opcodes.ARETURN)
method.instructions.add(exit)
def original = shape.of(method, [load, exit])
load.cst = 'another name'
assert shape.of(method, [load, exit]) != original

try {
    shape.of(method, method.instructions.toArray().toList())
    assert false : 'Labels identify targets, not executable operations'
} catch (IllegalStateException expected) {
    assert expected.message == 'Unsupported bytecode instruction: ' + LabelNode.name
}

def bootstrap = new Handle(Opcodes.H_INVOKESTATIC, 'java/lang/invoke/ConstantBootstraps', 'nullConstant',
    '(Ljava/lang/invoke/MethodHandles$Lookup;Ljava/lang/String;Ljava/lang/Class;)Ljava/lang/Object;', false)
load.cst = new ConstantDynamic('dynamicValue', 'Ljava/lang/Object;', bootstrap)
try {
    shape.of(method, [load, exit])
    assert false : 'A dynamic constant cannot be identified by its display text'
} catch (IllegalStateException expected) {
    assert expected.message.startsWith('Unsupported bytecode constant: dynamicValue')
}