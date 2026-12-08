package io.github.hyperisland.xposed.utils

import io.github.hyperisland.xposed.hook.SystemUI.BackGround.Blur.SystemUiReflection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import java.lang.reflect.Method

class WeakMemberCacheTest {
    class First { fun value() = "first" }
    class Second { fun value() = "second" }

    @Test fun absentOptionalApiIsNotLookedUpOnEveryAnimationFrame() {
        var resolutions = 0
        val cache = WeakMemberCache<Method> { type, name ->
            resolutions++
            runCatching { type.getDeclaredMethod(name) }.getOrNull()
        }
        repeat(1_000) { assertNull(cache.get(First::class.java, "unavailable")) }
        assertEquals(1, resolutions)
        assertEquals("first", cache.get(First::class.java, "value")!!.invoke(First()))
        assertEquals(2, resolutions)
    }

    @Test fun sameMemberNameIsIsolatedByActualClass() {
        val cache = WeakMemberCache<Method> { type, name -> type.getDeclaredMethod(name) }
        val first = cache.get(First::class.java, "value")!!
        val second = cache.get(Second::class.java, "value")!!
        assertEquals("first", first.invoke(First()))
        assertEquals("second", second.invoke(Second()))
        assertSame(first, cache.get(First::class.java, "value"))
    }

    class Overloads {
        fun value() = "empty"
        fun value(number: Int) = "number=$number"
        fun value(text: String) = "text=$text"
    }

    @Test fun exactSignaturesCacheHitsAndMissesIndependently() {
        val type = Overloads::class.java
        val integer = Int::class.javaPrimitiveType!!
        val string = String::class.java
        val target = Overloads()

        assertNull(SystemUiReflection.findMethod(type, "value", Boolean::class.javaPrimitiveType!!))
        val noArgs = SystemUiReflection.findMethod(type, "value")!!
        val withInt = SystemUiReflection.findMethod(type, "value", integer)!!
        val withText = SystemUiReflection.findMethod(type, "value", string)!!
        assertEquals("empty", noArgs.invoke(target))
        assertEquals("number=3", withInt.invoke(target, 3))
        assertEquals("text=hello", withText.invoke(target, "hello"))
        assertSame(withInt, SystemUiReflection.findMethod(type, "value", integer))
        assertSame(withText, SystemUiReflection.findMethod(type, "value", string))
    }

    @Test fun capacityEvictionAllowsPreviouslyAbsentApiToBeResolvedAgain() {
        var resolutions = 0
        val cache = WeakMemberCache<Method>(maxClasses = 1) { type, name ->
            resolutions++
            runCatching { type.getDeclaredMethod(name) }.getOrNull()
        }
        assertNull(cache.get(First::class.java, "absent"))
        val second = cache.get(Second::class.java, "value")!!
        assertEquals("second", second.invoke(Second()))
        assertNull(cache.get(First::class.java, "absent"))
        assertEquals(3, resolutions)
    }
}
