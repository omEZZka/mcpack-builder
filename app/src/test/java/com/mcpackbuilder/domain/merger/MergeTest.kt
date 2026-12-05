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

    @Test fun replacesAtomicArraysInsideMergedObjects() {
        fun json(s: String) = requireNotNull(JsonUtils.parseElement(s))
        val conflicts = mutableListOf<String>()
        val result = JsonUtils.mergeValue(
            json("""{"geometry":{"pivot":[1,2,3],"uv":[0,0]}}"""),
            json("""{"geometry":{"pivot":[4,5,6],"description":{"identifier":"geo"}}}"""),
            "model", conflicts::add
        )
        assertEquals(json("""{"geometry":{"pivot":[4,5,6],"uv":[0,0],"description":{"identifier":"geo"}}}"""), result)
        assertEquals(listOf("model/geometry/pivot"), conflicts)
    }

    @Test fun deduplicatesTextureListByName() {
        fun json(s: String) = requireNotNull(JsonUtils.parseElement(s))
        val conflicts = mutableListOf<String>()
        val result = JsonUtils.mergeValue(
            json("""[{"name":"a","textures":"a.png"},{"name":"b","textures":"old.png"}]"""),
            json("""[{"name":"b","textures":"new.png"},{"name":"c","textures":"c.png"}]"""),
            "textures/textures_list.json", conflicts::add
        )
        assertEquals(json("""[{"name":"a","textures":"a.png"},{"name":"b","textures":"new.png"},{"name":"c","textures":"c.png"}]"""), result)
        assertEquals(emptyList<String>(), conflicts)
    }

    @Test fun mergesFlipbookTexturesByAtlasTile() {
        fun json(s: String) = requireNotNull(JsonUtils.parseElement(s))
        val result = JsonUtils.mergeValue(
            json("""[{"atlas_tile":"a","frame":0},{"atlas_tile":"b","frame":3}]"""),
            json("""[{"atlas_tile":"b","frame":5},{"atlas_tile":"c","frame":0}]"""),
            "textures/flipbook_textures.json", mutableListOf<String>()::add
        )
        assertEquals(json("""[{"atlas_tile":"a","frame":0},{"atlas_tile":"b","frame":5},{"atlas_tile":"c","frame":0}]"""), result)
    }

    @Test fun keepsBothFieldsWhenIdentifiersDiffer() {
        fun json(s: String) = requireNotNull(JsonUtils.parseElement(s)) as kotlinx.serialization.json.JsonObject
        val result = JsonUtils.deepMerge(
            json("""{"description":{"identifier":"old","name":"First"}}"""),
            json("""{"description":{"identifier":"new","description":"Second"}}""")
        )
        assertEquals(json("""{"description":{"identifier":"new","name":"First","description":"Second"}}"""), result)
    }
}
