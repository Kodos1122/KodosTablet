package com.kodos.tablet

import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class McpProtocolTest {
    private val p = McpProtocol({ JSONArray().put(JSONObject().put("name", "go_home")) }) { n, a ->
        if (n == "screenshot") McpProtocol.McpResult("ok", byteArrayOf(1, 2, 3)) else McpProtocol.McpResult("did $n ${a.optString("x")}")
    }
    private fun rpc(s: String) = runBlocking { p.handle(JSONObject(s)) }

    @Test fun initializeReportsToolsCapability() {
        val r = rpc("""{"jsonrpc":"2.0","id":1,"method":"initialize","params":{}}""")!!.getJSONObject("result")
        assertEquals(McpProtocol.PROTOCOL, r.getString("protocolVersion")); assertTrue(r.getJSONObject("capabilities").has("tools"))
    }
    @Test fun notificationsGetNoResponse() = assertNull(rpc("""{"jsonrpc":"2.0","method":"notifications/initialized"}"""))
    @Test fun listsTools() = assertEquals("go_home", rpc("""{"jsonrpc":"2.0","id":2,"method":"tools/list"}""")!!.getJSONObject("result").getJSONArray("tools").getJSONObject(0).getString("name"))
    @Test fun callsToolAndReturnsText() {
        val r = rpc("""{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"tap","arguments":{"x":"7"}}}""")!!.getJSONObject("result")
        assertEquals("did tap 7", r.getJSONArray("content").getJSONObject(0).getString("text")); assertFalse(r.getBoolean("isError"))
    }
    @Test fun imageContentIsBase64() {
        val c = rpc("""{"jsonrpc":"2.0","id":4,"method":"tools/call","params":{"name":"screenshot"}}""")!!.getJSONObject("result").getJSONArray("content")
        assertEquals("image", c.getJSONObject(1).getString("type")); assertEquals("AQID", c.getJSONObject(1).getString("data"))
    }
    @Test fun unknownMethodIsError() = assertEquals(-32601, rpc("""{"jsonrpc":"2.0","id":5,"method":"nope"}""")!!.getJSONObject("error").getInt("code"))
    @Test fun missingToolNameIsInvalidParams() = assertEquals(-32602, rpc("""{"jsonrpc":"2.0","id":6,"method":"tools/call","params":{}}""")!!.getJSONObject("error").getInt("code"))
}
