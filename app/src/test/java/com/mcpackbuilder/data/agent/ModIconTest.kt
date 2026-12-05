package com.mcpackbuilder.data.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ModIconTest {
    private val palette = """["#000000","#ffffff"]"""
    private val rows = List(12) { "000000000000" }.joinToString(",") { "\"$it\"" }
    private val valid = """{"palette":$palette,"rows":[$rows]}"""

    @Test fun parsesJsonInsideCodeFence() {
        val svg = ModIcon.svg("```json\n$valid\n```")
        assertTrue(svg.startsWith("<svg"))
        assertTrue(svg.endsWith("</svg>"))
        assertEquals(144, svg.windowed("<rect".length) { it == "<rect" }.count { it })
    }

    @Test fun parsesJsonSurroundedByText() {
        assertEquals(ModIcon.svg(valid), ModIcon.svg("Вот иконка: $valid Надеюсь, помогло."))
    }

    @Test fun rejectsResponseWithoutJson() {
        assertThrows(IllegalArgumentException::class.java) { ModIcon.svg("Не смог нарисовать") }
    }

    @Test fun rejectsInvalidPalette() {
        val bad = """{"palette":["red","#ffffff"],"rows":[$rows]}"""
        assertThrows(IllegalArgumentException::class.java) { ModIcon.svg(bad) }
    }
}
