package com.furina.classtools.data.knowledge

import java.io.File
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class NativeKnowledgeReaderTest {
    @Test
    fun opensArticleAndFlipsCardEntirelyOnDevice() {
        val model = KnowledgeEngine(File("src/main/assets/knowledge/reader.js").readText())
        fun run(json: String) = Json.parseToJsonElement(model.send(json)).jsonObject
        fun effect(out: JsonObject) =
            out.getValue("effects").jsonArray.first().jsonObject.getValue("id").jsonPrimitive.int
        var out = run("""{"type":"start","article":"sample"}""")
        out = run("""{"type":"reply","id":${effect(out)},"status":200,"data":{"sid":"99990002"}}""")
        out =
            run(
                """{"type":"reply","id":${effect(out)},"status":200,"data":{"id":"sample","version":1,"document":{"title":"速度","blocks":[{"id":"one","type":"flashcards","version":1,"props":{"cards":[{"front":"单位","back":"米每秒"}]}}]}}}"""
            )
        val cards = out.getValue("page").jsonObject.getValue("cards").jsonArray
        val button =
            cards
                .flatMap { it.jsonObject.getValue("buttons").jsonArray }
                .map { it.jsonObject }
                .first {
                    it.getValue("label").jsonPrimitive.content.contains("翻") ||
                        it.getValue("label").jsonPrimitive.content.contains("答案")
                }
        out = run("""{"type":"action","key":${button.getValue("key")}}""")
        assertTrue(out.toString().contains("米每秒"))
        assertTrue(out.getValue("effects").jsonArray.isEmpty())
    }

    @Test
    fun runsBoundedExampleInShippedEngine() {
        val model = KnowledgeEngine(File("src/main/assets/knowledge/reader.js").readText())
        fun run(json: String) = Json.parseToJsonElement(model.send(json)).jsonObject
        fun effect(out: JsonObject) =
            out.getValue("effects").jsonArray.first().jsonObject.getValue("id").jsonPrimitive.int
        var out = run("""{"type":"start","article":"sample"}""")
        out = run("""{"type":"reply","id":${effect(out)},"status":200,"data":{"sid":"99990002"}}""")
        out =
            run(
                """{"type":"reply","id":${effect(out)},"status":200,"data":{"id":"sample","version":1,"document":{"title":"速度","blocks":[{"id":"one","type":"code","version":1,"props":{"language":"javascript","source":"let s=0;for(let i=0;i<7;i++)s=s+6;console.log(s)"}}]}}}"""
            )
        val cards = out.getValue("page").jsonObject.getValue("cards").jsonArray
        val button =
            cards
                .flatMap { it.jsonObject.getValue("buttons").jsonArray }
                .map { it.jsonObject }
                .first { it.getValue("label").jsonPrimitive.content == "运行预览" }
        out = run("""{"type":"action","key":${button.getValue("key")}}""")
        assertTrue(out.toString().contains("\"42\""))
        assertTrue(out.getValue("effects").jsonArray.isEmpty())
    }

    @Test
    fun requestStaysAtKnowledgeOrigin() {
        assertTrue(
            KnowledgeReaderApi.address("articles/sample?share=valid")
                .encodedPath
                .endsWith("/articles/sample")
        )
        for (path in listOf("//outside.invalid/", "../elsewhere", "https://outside.invalid/foo")) {
            assertThrows(IllegalArgumentException::class.java) { KnowledgeReaderApi.address(path) }
        }
    }
}
