package app.foundation.feature.settings

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.foundation.designsystem.AppLanguage
import app.foundation.designsystem.ButtonKind
import app.foundation.designsystem.FieldKind
import app.foundation.designsystem.Icons
import app.foundation.designsystem.Tone
import app.foundation.designsystem.Ui
import app.foundation.designsystem.UiBadge
import app.foundation.designsystem.UiButton
import app.foundation.designsystem.UiCard
import app.foundation.designsystem.UiChoice
import app.foundation.designsystem.UiDialog
import app.foundation.designsystem.UiDivider
import app.foundation.designsystem.UiField
import app.foundation.designsystem.UiIcon
import app.foundation.designsystem.UiIconButton
import app.foundation.designsystem.UiNotice
import app.foundation.designsystem.UiPage
import app.foundation.designsystem.UiRow
import app.foundation.designsystem.UiScreen
import app.foundation.designsystem.UiText
import app.foundation.designsystem.reasonText
import app.foundation.designsystem.resources.Res as Shared
import app.foundation.designsystem.resources.cancel
import app.foundation.designsystem.resources.try_again
import app.foundation.driver.CurrentWorkspace
import app.foundation.driver.Driver
import app.foundation.driver.Refused
import app.foundation.feature.settings.resources.*
import app.foundation.proto.workspaces.Invitation
import app.foundation.proto.workspaces.Member
import app.foundation.proto.workspaces.MemberList
import app.foundation.proto.workspaces.Role
import app.foundation.proto.workspaces.Workspace
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

data class MembersState(val list: MemberList? = null, val myId: String? = null, val refused: Refused? = null)

class MembersModel(
    private val driver: Driver,
    private val workspaces: CurrentWorkspace,
    private val workspaceId: String,
) : ViewModel() {
    private val mutable = MutableStateFlow(MembersState())
    val state: StateFlow<MembersState> = mutable.asStateFlow()

    /** Null when it is gone, or this person was removed from it. */
    val workspace: StateFlow<Workspace?> = workspaces.all.filterNotNull().map { all -> all.find { it.id == workspaceId } }
        .stateIn(viewModelScope, SharingStarted.Eagerly, workspaces.all.value?.find { it.id == workspaceId })
    val task = Task(viewModelScope)

    init {
        tryAgain()
    }

    fun tryAgain() {
        viewModelScope.launch { read() }
    }

    fun invite(email: String, role: Role, language: String, done: () -> Unit) = task.run {
        driver.workspaces.invite(workspaceId, email, role, language)
        done()
        read()
    }

    fun cancelInvitation(invitation: Invitation) = task.run {
        driver.workspaces.cancelInvitation(workspaceId, invitation.id)
        read()
    }

    fun remove(member: Member, done: () -> Unit) = task.run {
        driver.workspaces.removeMember(workspaceId, member.user_id)
        done()
        read()
    }

    fun changeRole(member: Member, role: Role, done: () -> Unit) = task.run {
        if (role != member.role) driver.workspaces.changeRole(workspaceId, member.user_id, role)
        done()
        read()
    }

    fun leave(done: () -> Unit) = task.run {
        driver.workspaces.leave(workspaceId)
        done()
    }

    private suspend fun read() {
        mutable.value = try {
            MembersState(driver.workspaces.members(workspaceId), driver.accounts.me().id)
        } catch (refused: Refused) {
            mutable.value.copy(refused = refused)
        }
    }
}

private sealed interface Asking {
    data object Leave : Asking
    data class Change(val member: Member) : Asking
    data class Remove(val member: Member) : Asking
}

@Composable
fun MembersScreen(model: MembersModel, onBack: () -> Unit) {
    val state by model.state.collectAsStateWithLifecycle()
    val task by model.task.state.collectAsStateWithLifecycle()
    val workspace by model.workspace.collectAsStateWithLifecycle()
    var inviting by rememberSaveable { mutableStateOf(false) }
    var asking by remember { mutableStateOf<Asking?>(null) }
    val role = workspace?.role ?: Role.ROLE_MEMBER
    val manages = role == Role.ROLE_ADMIN || role == Role.ROLE_OWNER

    UiScreen(stringResource(Res.string.members), onBack = onBack, actions = {
        if (manages) {
            UiIconButton(Icons.Plus, stringResource(Res.string.invite), {
                model.task.forget()
                inviting = true
            })
        }
    }) {
        UiPage {
            val refused = state.refused ?: task.refused.takeIf { !inviting && asking == null }
            refused?.let {
                UiNotice(reasonText(it.key)) {
                    UiButton(stringResource(Shared.string.try_again), {
                        model.task.forget()
                        model.tryAgain()
                    }, kind = ButtonKind.Secondary)
                }
            }
            val list = state.list
            if (list == null) {
                if (state.refused == null) UiCard { LoadingRow() }
                return@UiPage
            }
            UiCard {
                list.items.forEachIndexed { index, member ->
                    if (index > 0) UiDivider()
                    // An owner can only be changed by another owner, and nobody changes themself.
                    val changeable = manages && member.user_id != state.myId && (role == Role.ROLE_OWNER || member.role != Role.ROLE_OWNER)
                    val change = {
                        model.task.forget()
                        asking = Asking.Change(member)
                    }
                    UiRow(member.name, detail = member.email, onClick = change.takeIf { changeable }) {
                        UiBadge(member.role.text())
                        if (changeable) UiIcon(Icons.ChevronRight)
                    }
                }
            }
            if (list.invitations.isNotEmpty()) {
                UiCard(title = stringResource(Res.string.invited)) {
                    list.invitations.forEachIndexed { index, invitation ->
                        if (index > 0) UiDivider()
                        UiRow(invitation.email, detail = invitation.role.text()) {
                            UiIconButton(
                                Icons.Close, stringResource(Res.string.cancel_invitation, invitation.email),
                                { model.cancelInvitation(invitation) }, Modifier.offset(x = 8.dp), enabled = !task.busy,
                            )
                        }
                    }
                }
            }
            UiButton(stringResource(Res.string.leave), {
                model.task.forget()
                asking = Asking.Leave
            }, Modifier.fillMaxWidth(), ButtonKind.Secondary)
        }
    }

    if (inviting) Invite(model, task) { inviting = false }
    when (val now = asking) {
        null -> Unit
        is Asking.Leave -> Confirm(
            stringResource(Res.string.leave_title, workspace?.name.orEmpty()), stringResource(Res.string.leave_text),
            stringResource(Res.string.leave_short), task, { asking = null },
        ) { model.leave(onBack) }
        is Asking.Change -> Change(now.member, role, task, { asking = null }, { asking = Asking.Remove(now.member) }) {
            model.changeRole(now.member, it) { asking = null }
        }
        is Asking.Remove -> Confirm(
            stringResource(Res.string.remove_title, now.member.name), stringResource(Res.string.remove_text),
            stringResource(Res.string.remove_short), task, { asking = null },
        ) { model.remove(now.member) { asking = null } }
    }
}

@Composable
private fun Role.text() = stringResource(
    when (this) {
        Role.ROLE_OWNER -> Res.string.owner
        Role.ROLE_ADMIN -> Res.string.admin
        else -> Res.string.member
    },
)

@Composable
private fun Change(member: Member, mine: Role, task: TaskState, onClose: () -> Unit, onRemove: () -> Unit, onSave: (Role) -> Unit) {
    var role by rememberSaveable { mutableStateOf(member.role) }
    UiDialog(member.name, onClose, actions = {
        UiButton(stringResource(Res.string.remove_short), onRemove, kind = ButtonKind.Secondary)
        UiButton(stringResource(Res.string.save), { onSave(role) }, busy = task.busy)
    }) {
        // Nobody can make someone more than they are themself.
        val roles = listOf(Role.ROLE_MEMBER, Role.ROLE_ADMIN, Role.ROLE_OWNER).filter { it.value <= mine.value }
        UiChoice(roles.map { it to it.text() }, role, { role = it }, Modifier.fillMaxWidth())
        UiText(stringResource(role.help()), color = Ui.colors.text2)
        task.refused?.let { UiNotice(reasonText(it.key)) }
    }
}

private fun Role.help() = when (this) {
    Role.ROLE_OWNER -> Res.string.owner_help
    Role.ROLE_ADMIN -> Res.string.admin_help
    else -> Res.string.member_help
}

@Composable
private fun Confirm(title: String, text: String, button: String, task: TaskState, onClose: () -> Unit, onYes: () -> Unit) {
    UiDialog(title, onClose, actions = {
        UiButton(stringResource(Shared.string.cancel), onClose, kind = ButtonKind.Secondary)
        UiButton(button, onYes, kind = ButtonKind.Danger, busy = task.busy)
    }) {
        UiText(text, color = Ui.colors.text2)
        task.refused?.let { UiNotice(reasonText(it.key)) }
    }
}

@Composable
private fun Invite(model: MembersModel, task: TaskState, onClose: () -> Unit) {
    var email by rememberSaveable { mutableStateOf("") }
    var role by rememberSaveable { mutableStateOf(Role.ROLE_MEMBER) }
    val language = AppLanguage.current
    val send = { model.invite(email, role, language, onClose) }
    UiDialog(stringResource(Res.string.invite), onClose, actions = {
        UiButton(stringResource(Shared.string.cancel), onClose, kind = ButtonKind.Secondary)
        UiButton(stringResource(Res.string.send_invite), send, busy = task.busy)
    }) {
        UiText(stringResource(Res.string.invite_text), color = Ui.colors.text2)
        UiField(
            stringResource(Res.string.email), email, { email = it }, kind = FieldKind.Email,
            error = task.refused?.let { reasonText(it.key) }, onDone = send,
        )
        UiChoice(
            listOf(Role.ROLE_MEMBER to Role.ROLE_MEMBER.text(), Role.ROLE_ADMIN to Role.ROLE_ADMIN.text()),
            role, { role = it }, Modifier.fillMaxWidth(),
        )
    }
}
