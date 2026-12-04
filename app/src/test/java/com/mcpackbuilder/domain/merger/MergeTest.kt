package com.mcpackbuilder.domain.merger

import org.junit.Assert.assertEquals
import org.junit.Test

class MergeTest {
    @Test fun mergesNamedBonesWithoutConcatenatingCoordinates() {
        fun json(s: String) = requireNotNull(JsonUtils.parseElement(s))
        val conflicts = mutableListOf<String>()
        val result = JsonUtils.mergeValue(json("""{"bones":[{"name":"body","pivot":[1,2,3],"parent":"root"},{"name":"arm"}]}"""),
            json("""{"bones":[{"name":"body","pivot":[4,5,6]},{"name":"leg"}]}"""), "geometry", conflicts::add)
        assertEquals(json("""{"bones":[{"name":"body","parent":"root","pivot":[4,5,6]},{"name":"arm"},{"name":"leg"}]}"""), result)
        assertEquals(listOf("geometry/bones/body/pivot"), conflicts)
    }
}
