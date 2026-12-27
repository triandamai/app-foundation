package app.foundation.testing

import app.foundation.driver.Browser
import app.foundation.driver.Driver
import app.foundation.driver.Events
import app.foundation.driver.Preferences
import app.foundation.driver.Refused
import app.foundation.proto.ProtoCalls
import app.foundation.proto.accounts.NewDevice
import app.foundation.proto.sync.DataChanged
import app.foundation.proto.sync.Event
import app.foundation.proto.sync.SyncStatus
import com.squareup.wire.ProtoAdapter

/** Stands in for the SDK. Tell it what to answer with [on], and see what was asked in [requests]. */
class FakeServer : ProtoCalls {
    val requests = mutableListOf<Any>()
    private val answers = mutableMapOf<String, suspend (Any) -> Any>()
    private val events = Events()
    private val stored = mutableMapOf<String, String>()

    /** Gets the address that was opened, and gives what it sends back. */
    var website: suspend (address: String) -> Map<String, String>? = { null }

    val driver = Driver(
        calls = this,
        reported = events,
        device = NewDevice(name = "Test computer", platform = "macos"),
        preferences = object : Preferences {
            override fun read(key: String) = stored[key]
            override fun write(key: String, value: String?) {
                if (value == null) stored.remove(key) else stored[key] = value
            }
        },
        browser = object : Browser {
            override suspend fun visit(page: (to: String) -> String) = website(page("app"))
        },
    )

    /** [path] is such as `notes/Create`. Throw [Refused] to refuse. */
    @Suppress("UNCHECKED_CAST")
    fun <Q : Any> on(path: String, answer: suspend (Q) -> Any) {
        answers[path] = { answer(it as Q) }
    }

    fun status(status: SyncStatus) = events.tell(Event(status = status))

    fun changed(feature: String) = events.tell(Event(data_ = DataChanged(feature = feature)))

    inline fun <reified Q : Any> asked(): List<Q> = requests.filterIsInstance<Q>()

    @Suppress("UNCHECKED_CAST")
    override suspend fun <Q : Any, R : Any> call(
        feature: String,
        method: String,
        request: Q,
        encode: ProtoAdapter<Q>,
        decode: ProtoAdapter<R>,
    ): R {
        requests += request
        val answer = answers["$feature/$method"] ?: throw Refused("no_answer_for_$feature/$method")
        return answer(request) as R
    }
}
