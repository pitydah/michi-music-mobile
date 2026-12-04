package androidx.annotation
import kotlin.reflect.KClass
@Target(AnnotationTarget.CLASS, AnnotationTarget.FUNCTION) annotation class OptIn(vararg val markerClass: KClass<*>)
