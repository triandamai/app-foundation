package app.foundation.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.foundation.driver.CurrentWorkspace
import app.foundation.driver.Driver
import app.foundation.proto.accounts.Device
import app.foundation.proto.accounts.User
import app.foundation.proto.workspaces.Invitation
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn

data class SettingsState(
    /** Null while loading, or if this device doesn't know. */
    val user: User? = null,
    val devices: List<Device>? = null,
    val invitations: List<Invitation> = emptyList(),
    /** Why something is missing. */
    val problem: String? = null,
)

@OptIn(ExperimentalCoroutinesApi::class, ExperimentalUuidApi::class)
class SettingsModel(
    private val driver: Driver,
    val workspace: CurrentWorkspace,
    val appearance: Appearance,
) : ViewModel() {
    private val attempts = MutableStateFlow(0)
    val state: StateFlow<SettingsState> = attempts.flatMapLatest { read() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SettingsState())
    val status = driver.status
    val task = Task(viewModelScope)

    fun tryAgain() {
        attempts.value++
    }

    fun rename(name: String, done: () -> Unit) = task.run {
        driver.accounts.updateMe(name)
        done()
    }

    fun signOutDevice(device: Device) = task.run { driver.accounts.signOutDevice(device.id) }

    fun signOut() = task.run { driver.accounts.signOut() }

    fun choose(workspaceId: String) = task.run { workspace.choose(workspaceId) }

    fun createWorkspace(name: String, done: () -> Unit) = task.run {
        workspace.choose(driver.workspaces.create(name, Uuid.generateV7().toString()).id)
        done()
    }

    fun join(invitation: Invitation) = task.run {
        workspace.choose(driver.workspaces.acceptInvitation(invitation.id).id)
    }

    private fun read() = combine(
        driver.accounts.watchMe(),
        driver.accounts.watchListDevices(),
        driver.workspaces.watchMyInvitations(),
    ) { user, devices, invitations ->
        SettingsState(
            user.answer,
            devices.answer?.items?.sortedByDescending { it.current },
            invitations.answer?.items.orEmpty(),
            user.problem ?: devices.problem ?: invitations.problem,
        )
    }
}
