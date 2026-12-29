package com.lockstudio.depth

import android.graphics.Canvas
import java.lang.reflect.Modifier
import org.junit.Assert.assertEquals
import org.junit.Test

class StagedCanvasTest {
    /** A method that is not passed on would draw nothing, without a word. */
    @Test fun everyMethodOfCanvasIsPassedOn() {
        fun open(type: Class<*>) = type.declaredMethods
            .filter { Modifier.isPublic(it.modifiers) && !Modifier.isStatic(it.modifiers) && !Modifier.isFinal(it.modifiers) && !it.isSynthetic }
            .map { it.name + it.parameterTypes.joinToString(",", "(", ")") { type -> type.simpleName } }
        val passed = StagedCanvas::class.java.declaredMethods.map { it.name + it.parameterTypes.joinToString(",", "(", ")") { type -> type.simpleName } }
        // The last four are final on a phone and use the others.
        val known = setOf("setBitmap(Bitmap)", "scale(float,float,float,float)", "rotate(float,float,float)", "getMatrix()", "getClipBounds()")
        assertEquals(emptyList<String>(), open(Canvas::class.java) - passed.toSet() - known)
    }
}
