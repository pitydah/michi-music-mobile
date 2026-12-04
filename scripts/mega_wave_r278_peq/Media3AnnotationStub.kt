package androidx.annotation
import kotlin.reflect.KClass
annotation class OptIn(val markerClass: KClass<*>)
