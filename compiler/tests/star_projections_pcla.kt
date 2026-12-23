// Star projections and unconstrained type variables in builder inference (kt52838, kt66359 shapes).
open class Buildee<TV> {
    fun getTypeVariable(): TV = storage
    private var storage: TV = Any() as TV
}
class DerivedBuildee<TA> : Buildee<TA>()
fun <PTV> build(instructions: Buildee<PTV>.() -> Unit): Buildee<PTV> = DerivedBuildee<PTV>().apply(instructions)

class TypeVariableOwner<T> {
    fun <X> constrainTypeVariable(constraintSource: GenericType<X, T>): GenericType<X, T> = constraintSource
}
fun <OT> pcla(lambda: TypeVariableOwner<OT>.() -> GenericType<*, OT>): String = "pcla"
class GenericType<A, B>
class ConcreteType
fun <Y : Any> produceConstraintSource(): GenericType<Y, ConcreteType> = GenericType()
typealias ConstraintSource<Y> = GenericType<Y, ConcreteType>

fun main() {
    val b = build {
        this as DerivedBuildee<*>
        getTypeVariable()
    }
    println(b.getTypeVariable() != null)
    println(pcla { constrainTypeVariable(produceConstraintSource()) })
    println(pcla { constrainTypeVariable(ConstraintSource()) })
}
