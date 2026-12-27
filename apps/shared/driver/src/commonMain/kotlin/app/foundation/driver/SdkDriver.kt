package app.foundation.driver

import app.foundation.proto.ProtoCalls
import app.foundation.proto.accounts.NewDevice
import app.foundation.proto.sync.Event
import app.foundation.sdk.EventListener
import app.foundation.sdk.Sdk
import app.foundation.sdk.SdkFailure
import app.foundation.sdk.SecretStore
import com.squareup.wire.ProtoAdapter

/** The driver of the real app, and the switch for when it goes to the background. */
class RunningDriver internal constructor(val driver: Driver, private val sdk: Sdk) : AutoCloseable {
    fun setActive(active: Boolean) = sdk.setActive(active)

    override fun close() = sdk.close()
}

internal fun startDriver(
    serverUrl: String,
    folder: String,
    secrets: SecretStore,
    device: NewDevice,
    preferences: Preferences,
    browser: Browser,
): RunningDriver {
    val events = Events()
    val listener = object : EventListener {
        override fun onEvent(event: ByteArray) = events.tell(Event.ADAPTER.decode(event))
    }
    val sdk = Sdk(serverUrl, folder, secrets, listener)
    return RunningDriver(Driver(SdkCalls(sdk), events, device, preferences, browser), sdk)
}

private class SdkCalls(private val sdk: Sdk) : ProtoCalls {
    override suspend fun <Q : Any, R : Any> call(
        feature: String,
        method: String,
        request: Q,
        encode: ProtoAdapter<Q>,
        decode: ProtoAdapter<R>,
    ): R = try {
        decode.decode(sdk.call(feature, method, encode.encode(request)))
    } catch (failure: SdkFailure.Refused) {
        throw Refused(failure.key, failure.details)
    }
}
