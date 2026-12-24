package io.github.nekomizus.mytube

import io.github.nekomizus.mytube.data.Instance
import org.junit.Assert.*
import org.junit.Test

class InstanceTest {
    private fun address(input: String, port: String = "") = Instance.parse(input, port).address

    @Test fun bareLocalAddressesUseTheApiPort() {
        assertEquals("http://192.168.1.20:5001", address(" 192.168.1.20 "))
        assertEquals("http://10.0.2.2:5001", address("10.0.2.2"))
        assertEquals("http://localhost:5001", address("localhost"))
        assertEquals("http://lab.local:5001", address("LAB.local/"))
        assertEquals("http://172.16.15.1:5001", address("172.16.15.1"))
        assertEquals("http://172.31.255.255:5001", address("172.31.255.255"))
    }

    @Test fun publicHostsDefaultToHttps() {
        assertEquals("https://tube.example.org", address("TUBE.EXAMPLE.ORG/"))
        assertEquals("https://203.0.113.5", address("203.0.113.5"))
        assertEquals("https://172.32.0.1", address("172.32.0.1"))
        assertEquals("https://192.168.1.1", address("192.168.1.1", "443"))
    }

    @Test fun explicitUrlsUseTheirSchemeAndPort() {
        assertEquals("http://192.168.1.20", address("http://192.168.1.20"))
        assertEquals("https://192.168.1.20:7443", address("HTTPS://192.168.1.20/", "7443"))
        assertEquals("http://tube.local:5000", address("tube.local:5000"))
        assertEquals("https://example.org:8200", address("example.org", " 8200 "))
        assertEquals("https://example.org:8200", address("example.org:8200", "8200"))
        assertEquals("http://localhost:1", address("http://localhost", "1"))
        assertEquals("http://localhost:65535", address("localhost", "65535"))
    }

    @Test fun discoveryUrlCanBePastedAndItsCustomPortEdited() {
        val saved = Instance.parse("http://[::1]:5001/demo/api/v1/info")
        assertEquals("http://[::1]/demo", saved.addressWithoutPort)
        assertEquals("5001", saved.customPort)
        assertEquals(saved.address, address(saved.addressWithoutPort, saved.customPort))
        assertEquals("http://[::1]:5000/demo", address(saved.addressWithoutPort, "5000"))
        assertEquals("", Instance.parse("https://tube.example").customPort)
    }

    @Test fun ipv6WithAndWithoutBrackets() {
        assertEquals("http://[::1]:5001", address("::1"))
        assertEquals("http://[fd12:3456::42]:8080", address("fd12:3456::42", "8080"))
        assertEquals("http://[::1]:5000", address("[::1]:5000"))
        assertEquals("https://[2001:db8::1]:9000/app", address("https://[2001:db8::1]/app/", "9000"))
    }

    @Test fun prefixesAndVersionArePreservedExactlyOnce() {
        val server = Instance.parse("https://tube.example.org/base/api/v1/", "8043")
        assertEquals("https://tube.example.org:8043/base", server.address)
        assertEquals("https://tube.example.org:8043/base/api/v1/videos/nv:sm9",
            server.api("videos", "nv:sm9").toString())
        assertEquals("https://tube.example.org:8043/base/api/v1/media/key/image?ticket=a%2Bb",
            server.media("/api/v1/media/key/image?ticket=a%2Bb"))
        assertEquals("https://tube.example.org:8043/base/api/v1/media/key/image",
            server.media("/base/api/v1/media/key/image"))
        assertEquals(server.address, address(server.address))
    }

    @Test fun refusesAmbiguousOrOutOfRangePorts() {
        for (port in listOf("0", "65536", "-1", "+99", "a", "2.1", "9 0", "99999999999999")) {
            assertEquals(Instance.Problem.PORT, assertThrows(Instance.Invalid::class.java) {
                address("https://example.org", port)
            }.problem)
            assertThrows(Instance.Invalid::class.java) { address("example.org:$port") }
        }
        assertThrows(Instance.Invalid::class.java) { address("example.org:") }
        assertEquals(Instance.Problem.CONFLICT, assertThrows(Instance.Invalid::class.java) {
            address("http://localhost:5000", "5001")
        }.problem)
    }

    @Test fun refusesCredentialsMalformedHostsAndNonHttpUrls() {
        listOf("", " ", "http://", "://", "https:///no", "//no", "ftp://example.org", "file:///x",
            "javascript:alert(1)", "https://user:pass@example.org/", "user@example.org", "host?key=secret",
            "a#test", "example.org\\bad", "127.0.0", "192.168.1.256", "1.02.3.4", ".invalid",
            "bad domain", "ex..test", "ex/../bad", "ex/%2e./bad", "[::2", "bad\nhost").forEach { raw ->
            assertThrows(raw, Instance.Invalid::class.java) { address(raw) }
        }
    }

    @Test fun signedLinksRemainOnTheChosenInstallation() {
        val server = Instance.parse("https://video.example.org/app/")
        assertEquals("https://video.example.org/app/asset", server.media("asset"))
        assertNull(server.media("https://other.example/stream"))
        assertNull(server.media("https://video.example.org:5001/app/asset"))
        assertNull(server.media("http://video.example.org/app/asset"))
        assertNull(server.media("https://cdn.example/image?ticket=secret", artwork = true))
        assertNull(server.media("file:///sdcard/data", artwork = true))
        assertNull(server.media("content://other/data", artwork = true))
        assertNull(server.media("https://me:pass@cdn.example/pic", artwork = true))
        assertNull(server.media("//other.example/stream", artwork = true))
        assertEquals("https://cdn.example/image.jpg", server.media("https://cdn.example/image.jpg", artwork = true))
    }

    @Test fun pathSegmentsCannotOverrideTheApiRoot() {
        val server = Instance.parse("https://video.example.org")
        listOf("", "..", ".", "/me", "https://example.org").forEach {
            assertThrows(IllegalArgumentException::class.java) { server.api("videos", it) }
        }
        assertEquals("/api/v1/videos/%252e%252e", server.api("videos", "%2e%2e").encodedPath)
    }
}
