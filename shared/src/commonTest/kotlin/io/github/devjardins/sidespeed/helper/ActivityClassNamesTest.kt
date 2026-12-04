package io.github.devjardins.sidespeed.helper

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ActivityClassNamesTest {
    @Test fun acceptsSimpleAndNestedNames() {
        assertTrue(ActivityClassNames.isValid("com.foo.Main"))
        assertTrue(ActivityClassNames.isValid("com.foo.Main\$Launcher"))
        assertTrue(ActivityClassNames.isValid("a.b"))
        assertTrue(ActivityClassNames.isValid("_a._b"))
        assertTrue(ActivityClassNames.isValid("com.foo.Outer\$Inner\$Deep"))
        assertTrue(ActivityClassNames.isValid("com.foo.a1_b2"))
    }

    @Test fun rejectsAnonymousAndMalformedNames() {
        assertFalse(ActivityClassNames.isValid(""))
        assertFalse(ActivityClassNames.isValid(" "))
        assertFalse(ActivityClassNames.isValid("Main"))
        assertFalse(ActivityClassNames.isValid(".com.foo.Main"))
        assertFalse(ActivityClassNames.isValid("com.foo.Main."))
        assertFalse(ActivityClassNames.isValid("com..foo.Main"))
        assertFalse(ActivityClassNames.isValid("com.foo.Main\$"))
        assertFalse(ActivityClassNames.isValid("com.foo.Main\$\$Launcher"))
        assertFalse(ActivityClassNames.isValid("com.foo.Main\$1"))
        assertFalse(ActivityClassNames.isValid("com.foo.Main\$1Launcher"))
        assertFalse(ActivityClassNames.isValid("com.foo.1Main"))
        assertFalse(ActivityClassNames.isValid("com.foo.Main-Activity"))
        assertFalse(ActivityClassNames.isValid(" com.foo.Main"))
        assertFalse(ActivityClassNames.isValid("com.foo.Main "))
        assertFalse(ActivityClassNames.isValid("com.foo.Main\n"))
        assertFalse(ActivityClassNames.isValid("com.foo.Main Activity"))
    }

    @Test fun rejectsOverlongNames() {
        val ok = "a." + "b".repeat(251) + ".c"
        assertTrue(ok.length <= ActivityClassNames.MAX_LENGTH)
        assertTrue(ActivityClassNames.isValid(ok))
        assertTrue(ActivityClassNames.isValid("com.foo." + "A".repeat(246)))
        assertFalse(ActivityClassNames.isValid("com.foo." + "A".repeat(247) + ".Bar"))
        assertFalse(ActivityClassNames.isValid("a.".repeat(200)))
    }
}
