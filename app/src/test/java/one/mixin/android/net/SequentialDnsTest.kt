package one.mixin.android.net

import okhttp3.Dns
import java.io.IOException
import java.net.InetAddress
import kotlin.test.Test
import kotlin.test.assertEquals

class SequentialDnsTest {
    @Test
    fun fallsBackAfterIoException() {
        val fallback = listOf(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)))
        val dns = SequentialDns(
            Dns { throw IOException("DoH failed") },
            Dns { fallback },
        )

        assertEquals(fallback, dns.lookup("api.mixin.one"))
    }
}
