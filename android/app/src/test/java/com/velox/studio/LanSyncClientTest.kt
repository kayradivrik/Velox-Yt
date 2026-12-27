package com.velox.studio

import com.velox.studio.core.LanSyncClient
import org.junit.Assert.assertEquals
import org.junit.Test

class LanSyncClientTest {

    @Test
    fun parseHostAndPort_handlesBareIpAndCustomPortAndScheme() {
        assertEquals("192.168.1.42" to 48721, LanSyncClient.parseHostAndPort("192.168.1.42"))
        assertEquals("192.168.1.42" to 48721, LanSyncClient.parseHostAndPort(" 192.168.1.42:48721 "))
        assertEquals("10.0.0.15" to 50000, LanSyncClient.parseHostAndPort("http://10.0.0.15:50000/api/ping"))
        assertEquals("192.168.0.7" to 48721, LanSyncClient.parseHostAndPort("https://192.168.0.7/"))
    }
}
