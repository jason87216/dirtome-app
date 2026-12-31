package org.dirtome.core

import java.io.*
import java.util.zip.GZIPOutputStream
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

private fun JsonObject.s(k:String)=getValue(k).jsonPrimitive.content
private fun JsonObject.rows(k:String)=getValue(k).jsonArray.map { it.jsonObject }
private fun JsonObject.names(k:String)=get(k)?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty()
private val base=File("../../../dirtome")
private val fixture=Json.parseToJsonElement(base.resolve("tests/fixtures/android-v1-cases.json").readText()).jsonObject
private val root=fixture.getValue("known_folders").jsonObject.s("InternalStorage")
private fun load(s:String):Rules {
    val out=ByteArrayOutputStream()
    GZIPOutputStream(out).use { it.write(s.toByteArray()) }
    return Rules.load(out.toByteArray().inputStream(),root)
}
class ContractTest {
    @Test fun truthTable() {
        val cases=fixture.rows("truth_table_cases")
        assertEquals(48,cases.size)
        cases.forEach {
            val result=derive(it.s("required_by"),it.s("user_data"),it.s("recovery"))
            assertEquals(it.toString(),it.s("expected_light"),result.light)
            assertEquals(it.toString(),it.s("expected_reason_code"),result.reason)
        }
    }
    private fun check(c:JsonObject,r:Match) {
        assertEquals(c.s("name"),c.s("expected_light"),r.light)
        assertEquals(c.s("name"),c.s("expected_reason_code"),r.reason)
        assertEquals(c.s("name"),c["expected_rule_id"]?.jsonPrimitive?.contentOrNull,r.id)
        if ("expected_inherited_from" in c) assertEquals(c.s("name"),c["expected_inherited_from"]?.jsonPrimitive?.contentOrNull,r.inheritedFrom)
    }
    @Test fun bundleMatches() {
        val rules=base.resolve("dist/rules.android.zh-TW.v1.json.gz").inputStream().use { Rules.load(it,root) }
        val cases=fixture.rows("match_cases")
        assertTrue(cases.isNotEmpty())
        cases.forEach { c ->
            val path=c.s("path")
            check(c,rules.evaluate(path,path in fixture.names("reparse_points")) { p ->
                if(p in fixture.names("unreadable_dirs")) null else fixture.getValue("fs_children").jsonObject.names(p).toSet()
            })
        }
    }
    @Test fun failClosed() {
        fixture.rows("fail_closed_cases").forEach { c ->
            check(c,load(c.getValue("bundle").toString()).evaluate(c.s("target_path")) { p ->
                if(p in c.names("unreadable_dirs")) null else emptySet()
            })
        }
    }
    @Test fun rejectMissingPaths() {
        assertThrows(IllegalArgumentException::class.java) {
            load("""{"schema":1,"revision":1,"locale":"zh-TW","platform":"android","rules":[{"match":{}}]}""")
        }
    }
}
