package io.github.hyperisland.xposed.hook.SystemUI.outline

import io.github.hyperisland.xposed.utils.WeakMemberCache
import java.lang.reflect.Field
import java.lang.reflect.Method

private val noArgMethods = WeakMemberCache<Method> { type, name ->
    var current: Class<*>? = type
    var found: Method? = null
    while (current != null && found == null) {
        found = runCatching { current.getDeclaredMethod(name).apply { isAccessible = true } }.getOrNull()
        current = current.superclass
    }
    found
}
private val fields = WeakMemberCache<Field> { type, name ->
    var current: Class<*>? = type
    var found: Field? = null
    while (current != null && found == null) {
        found = runCatching { current.getDeclaredField(name).apply { isAccessible = true } }.getOrNull()
        current = current.superclass
    }
    found
}

internal fun invokeNoArg(target: Any, methodName: String): Any? {
    return runCatching {
        val method = findNoArgMethod(target.javaClass, methodName) ?: return null
        method.isAccessible = true
        method.invoke(target)
    }.getOrNull()
}

internal fun findNoArgMethod(clazz: Class<*>, name: String): Method? {
    return noArgMethods.get(clazz, name)
}

internal fun readFieldValue(instance: Any, fieldName: String): Any? {
    return fields.get(instance.javaClass, fieldName)?.get(instance)
}
