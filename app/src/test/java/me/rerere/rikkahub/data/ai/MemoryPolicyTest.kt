package me.rerere.rikkahub.data.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryPolicyTest {
    @Test fun authorizationIsForTheActualServiceAndRoute() {
        val allowed = MemoryPolicy.endpoint("https://API.Example.com:443/v1/responses")
        assertEquals("https://api.example.com/v1/responses", allowed)
        for (address in listOf(
            "https://api.example.com.proxy.test/v1/responses",
            "https://api.example.com:9443/v1/responses",
            "https://api.example.com/v2/responses",
            "http://api.example.com/v1/responses",
        )) assertNotEquals(allowed, MemoryPolicy.endpoint(address))
        assertEquals("http://192.168.1.12:8080/v1", MemoryPolicy.endpoint("http://192.168.1.12:8080/v1"))
    }

    @Test fun ambiguousOrCredentialBearingAddressesAreNotOffered() {
        for (address in listOf(
            "https://user:secret@proxy.test/x",
            "https://proxy.test/path?key=secret",
            "https://proxy.test:88888/x",
            "https://proxy.test/tenant/../x",
            "file:///private",
            "proxy.test",
        )) assertNull(MemoryPolicy.endpoint(address))
    }

    @Test fun projectNameAliasOrRelevantKeywordCanSelectAFile() {
        assertTrue(MemoryPolicy.matches("MioraHub 介绍", listOf("miorahub"), ""))
        assertTrue(MemoryPolicy.matches("修改提案的配色", listOf("提案"), ""))
        assertTrue(MemoryPolicy.matches("monthly invoices", emptyList(), "invoices and receipts"))
        assertFalse(MemoryPolicy.matches("天气怎么样", listOf("提案"), "项目进度"))
    }
}
