package org.dirtome.app

import java.io.ByteArrayOutputStream
import java.net.URL
import java.security.cert.Certificate
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.runBlocking
import org.dirtome.core.promptFor
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34])
class AiClientTest {
    private val profile=AiProfile("demo","sandbox","https://example.invalid/v1","demo-model","")
    private class Response(url:URL,val json:String,val status:Int=200):HttpsURLConnection(url) {
        val body=ByteArrayOutputStream()
        override fun getOutputStream()=body
        override fun getInputStream()=json.byteInputStream()
        override fun getResponseCode()=status
        override fun usingProxy()=false
        override fun connect()=Unit
        override fun disconnect()=Unit
        override fun getCipherSuite()="fake"
        override fun getServerCertificates()=emptyArray<Certificate>()
        override fun getLocalCertificates()=emptyArray<Certificate>()
    }

    @Test fun answerUsesOnlyExplicitPreview() {
        lateinit var sent:Response
        val client=CompatibleClient {
            Response(it,"""{"choices":[{"finish_reason":"stop","message":{"content":"sample"}}]}""").also { sent=it }
        }
        val answer=runBlocking { client.submitPreview(profile,"user-edited") }
        assertEquals("sample",answer)
        assertEquals("/v1/chat/completions",sent.url.path)
        assertFalse(sent.instanceFollowRedirects)
        val request=JSONObject(sent.body.toString("UTF-8"))
        assertEquals(1,request.getJSONArray("messages").length())
        assertEquals("user-edited",request.getJSONArray("messages").getJSONObject(0).getString("content"))
        runBlocking { client.ask(profile,"/private/notes/DCIM") }
        assertEquals(promptFor("DCIM"),JSONObject(sent.body.toString("UTF-8")).getJSONArray("messages").getJSONObject(0).getString("content"))
    }
    @Test fun truncationAndRedirectsFailClosed() {
        for((status,body) in listOf(
            302 to "redirect", 401 to "secret",200 to "not json",
            200 to """{"choices":[{"finish_reason":"length","message":{"content":"incomplete"}}]}""",
            200 to """{"choices":[{"finish_reason":"stop","message":{"content":" "}}]}"""
        )) {
            val client=CompatibleClient { Response(it,body,status) }
            assertThrows(AiError::class.java) { runBlocking { client.ask(profile,"DCIM") } }
        }
    }
    @Test fun noRequestForHttp() {
        val client=CompatibleClient { error("must not connect") }
        assertThrows(AiError::class.java) { runBlocking { client.models("http://example.invalid","") } }
    }
    @Test fun listModels() {
        val client=CompatibleClient {
            Response(it,"""{"data":[{"id":"small"},{"id":"large"}]}""")
        }
        assertEquals(listOf("large","small"),runBlocking { client.models(profile.url,"") })
    }
}
