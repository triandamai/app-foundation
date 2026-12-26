package app.foundation.sdk

import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

private class NoSecrets : SecretStore {
    override fun read(key: String): String? = null
    override fun write(key: String, value: String) = Unit
    override fun remove(key: String) = Unit
}

private class NoEvents : EventListener {
    override fun onEvent(event: ByteArray) = Unit
}

class SdkTest {
    @Test
    fun `rust answers and its errors arrive`() = runTest {
        val folder = createTempDirectory().toString()
        val sdk = Sdk("http://localhost:1", folder, NoSecrets(), NoEvents())
        // An empty message, since nothing is signed in, online, unsent or a problem.
        assertTrue(sdk.call("sync", "Status", byteArrayOf()).isEmpty())
        val failure = assertFailsWith<SdkFailure.Refused> { sdk.call("notes", "List", byteArrayOf()) }
        assertEquals("signed_out", failure.key)
        sdk.close()
    }
}
