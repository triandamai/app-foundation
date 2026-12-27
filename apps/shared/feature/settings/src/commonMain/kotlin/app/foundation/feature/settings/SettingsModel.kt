package app.foundation.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.foundation.driver.CurrentWorkspace
import app.foundation.driver.Driver
import app.foundation.driver.Refused
import app.foundation.proto.accounts.Device
import app.foundation.proto.accounts.User
import app.foundation.proto.workspaces.Invitation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SettingsState(
    /** Null while loading, or if it can't be read right now. */
    val user: User? = null,
    val devices: List<Device>? = null,
    val invitations: List<Invitation> = emptyList(),
    val refused: Refused? = null,
)

class SettingsModel(
    private val driver: Driver,
    val workspace: CurrentWorkspace,
    val appearance: Appearance,
) : ViewModel() {
    private val mutable = MutableStateFlow(SettingsState())
    val state: StateFlow<SettingsState> = mutable.asStateFlow()
    val status = driver.status
    val task = Task(viewModelScope)

    init {
        viewModelScope.launch {
            // Again when the connection is back.
            driver.status.map { it.online }.distinctUntilChanged().collect { read() }
        }
    }

    fun tryAgain() {
        viewModelScope.launch { read() }
    }

    fun rename(name: String, done: () -> Unit) = task.run {
        val user = driver.accounts.updateMe(name)
        mutable.update { it.copy(user = user) }
        done()
    }

    fun signOutDevice(device: Device) = task.run {
        driver.accounts.signOutDevice(device.id)
        mutable.update { it.copy(devices = driver.accounts.listDevices().items) }
    }

    fun signOut() = task.run { driver.accounts.signOut() }

    fun createWorkspace(name: String, done: () -> Unit) = task.run {
        workspace.choose(driver.workspaces.create(name).id)
        done()
    }

    fun join(invitation: Invitation) = task.run {
        workspace.choose(driver.workspaces.acceptInvitation(invitation.id).id)
        mutable.update { it.copy(invitations = driver.workspaces.myInvitations().items) }
    }

    private suspend fun read() = try {
        val user = driver.accounts.me()
        val devices = driver.accounts.listDevices().items.sortedByDescending { it.current }
        val invitations = driver.workspaces.myInvitations().items
        mutable.value = SettingsState(user, devices, invitations)
    } catch (refused: Refused) {
        // What is known stays.
        mutable.update { it.copy(refused = refused) }
    }
}
