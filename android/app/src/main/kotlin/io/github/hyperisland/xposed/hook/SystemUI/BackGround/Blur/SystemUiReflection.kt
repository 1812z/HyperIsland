package io.github.hyperisland.xposed.hook.SystemUI.BackGround.Blur

import io.github.hyperisland.xposed.utils.WeakMemberCache
import java.lang.reflect.Field
import java.lang.reflect.Method

internal object SystemUiReflection {
    private val methods = WeakMemberCache<Method> { type, name -> resolveMethod(type, name) }
    private val fields = WeakMemberCache<Field>(resolve = ::resolveField)

    private val bootLoader = Any::class.java.classLoader

    fun findMethod(clazz: Class<*>, name: String, vararg types: Class<*>): Method? {
        if (types.isEmpty()) return methods.get(clazz, name)
        // The names of boot classes identify their types. Plugin classes can have the same
        // name across loaders, so resolve those signatures using the supplied Class objects.
        if (types.any { it.classLoader !== bootLoader && it.classLoader != null }) {
            return resolveMethod(clazz, name, *types)
        }
        val signature = types.joinToString(separator = ",", prefix = "$name(", postfix = ")") { it.name }
        return methods.get(clazz, signature) { type, _ -> resolveMethod(type, name, *types) }
    }

    fun findField(clazz: Class<*>, name: String): Field? = fields.get(clazz, name)

    private fun resolveMethod(clazz: Class<*>, name: String, vararg types: Class<*>): Method? {
        runCatching {
            return clazz.getMethod(name, *types).apply { isAccessible = true }
        }
        var current: Class<*>? = clazz
        while (current != null) {
            runCatching {
                return current.getDeclaredMethod(name, *types).apply { isAccessible = true }
            }
            current = current.superclass
        }
        return null
    }

    private fun resolveField(clazz: Class<*>, name: String): Field? {
        var current: Class<*>? = clazz
        while (current != null) {
            runCatching {
                return current.getDeclaredField(name).apply { isAccessible = true }
            }
            current = current.superclass
        }
        return null
    }
}
