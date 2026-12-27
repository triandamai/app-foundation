package app.foundation.feature.account

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.foundation.driver.Driver
import app.foundation.driver.Refused
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okio.ByteString.Companion.encodeUtf8

enum class Step {
    /** Email and password. */
    SignIn,

    /** Email, to get a code for a new account. */
    Create,

    /** The code from the email, and nothing else. */
    SignInCode,

    /** The code, a name and maybe a password. */
    CreateCode,

    /** The code and a new password. */
    ResetCode,
}

enum class Button { Main, Google, Code, Reset }

data class SignInState(
    val step: Step = Step.SignIn,
    val email: String = "",
    val password: String = "",
    val name: String = "",
    val code: String = "",
    /** The button that was pressed, while it works. */
    val busy: Button? = null,
    val refused: Refused? = null,
    /** Before a new code can be sent. */
    val waitSeconds: Int = 0,
    /** The website's page for signing in with Google. Null when the server can't do that. */
    val googlePage: String? = null,
) {
    val codeStep get() = step == Step.SignInCode || step == Step.CreateCode || step == Step.ResetCode
}

/** When it works, the driver's status says someone is signed in, and the app moves on. */
@OptIn(ExperimentalUuidApi::class)
class SignInModel(private val driver: Driver) : ViewModel() {
    private val mutable = MutableStateFlow(SignInState())
    val state: StateFlow<SignInState> = mutable.asStateFlow()
    private var countdown: Job? = null
    private var visit: Job? = null

    init {
        viewModelScope.launch { askForGoogle() }
    }

    private suspend fun askForGoogle() {
        while (true) {
            try {
                val page = driver.accounts.options().google_page
                return mutable.update { it.copy(googlePage = page.ifEmpty { null }) }
            } catch (refused: Refused) {
                // Without a connection nobody can sign in, so this can wait for it as well.
                if (refused.key != "offline") return
                delay(5_000)
            }
        }
    }

    fun email(value: String) = edit { copy(email = value) }
    fun password(value: String) = edit { copy(password = value) }
    fun name(value: String) = edit { copy(name = value) }
    fun code(value: String) = edit { copy(code = value.filter(Char::isDigit).take(CODE_LENGTH)) }

    /** The main button of the step. */
    fun go(language: String) {
        val now = state.value
        when (now.step) {
            Step.SignIn -> run { driver.accounts.signInWithPassword(now.email, now.password, driver.device) }
            Step.Create -> sendCode(Step.CreateCode, language)
            Step.SignInCode -> run {
                try {
                    driver.accounts.signInWithCode(now.email, now.code, driver.device)
                } catch (refused: Refused) {
                    if (refused.key != "no_account") throw refused
                    // The code still works, so only the name is missing.
                    mutable.update { it.copy(step = Step.CreateCode) }
                }
            }
            Step.CreateCode -> run {
                try {
                    driver.accounts.signUp(now.email, now.code, now.name, now.password.ifEmpty { null }, driver.device)
                } catch (refused: Refused) {
                    if (refused.key != "account_exists") throw refused
                    // The code proves the address is theirs.
                    driver.accounts.signInWithCode(now.email, now.code, driver.device)
                }
            }
            Step.ResetCode -> run {
                driver.accounts.resetPassword(now.email, now.code, now.password, driver.device)
            }
        }
    }

    /** In the browser. The code it comes back with only works with the secret that stays here. */
    fun google() {
        val page = state.value.googlePage ?: return
        visit = run(Button.Google) {
            val secret = "${Uuid.random()}${Uuid.random()}"
            val challenge = secret.encodeUtf8().sha256().base64Url().trimEnd('=')
            val back = driver.browser.visit { to -> "$page?to=$to&challenge=$challenge" } ?: return@run
            val problem = back["problem"]
            if (problem == "cancelled") return@run
            if (problem != null) throw Refused(problem)
            driver.accounts.signInWithGoogle(back["code"].orEmpty(), secret, driver.device)
        }
    }

    fun stopGoogle() {
        visit?.cancel()
    }

    fun signInWithCode(language: String) = sendCode(Step.SignInCode, language, Button.Code)

    fun resetPassword(language: String) = sendCode(Step.ResetCode, language, Button.Reset)

    fun sendAgain(language: String) = sendCode(state.value.step, language, Button.Code)

    fun createAccount() = edit { copy(step = Step.Create, password = "") }

    fun back() = edit { copy(step = Step.SignIn, code = "", password = "", name = "") }

    private fun sendCode(next: Step, language: String, button: Button = Button.Main) = run(button) {
        val sent = driver.accounts.sendCode(state.value.email, language)
        mutable.update { it.copy(step = next, code = "", password = "", waitSeconds = sent.next_code_in_seconds) }
        countdown?.cancel()
        countdown = viewModelScope.launch {
            while (state.value.waitSeconds > 0) {
                delay(1_000)
                mutable.update { it.copy(waitSeconds = it.waitSeconds - 1) }
            }
        }
    }

    private fun edit(change: SignInState.() -> SignInState) = mutable.update { it.change().copy(refused = null) }

    private fun run(button: Button = Button.Main, work: suspend () -> Unit): Job? {
        if (state.value.busy != null) return null
        mutable.update { it.copy(busy = button, refused = null) }
        return viewModelScope.launch {
            try {
                work()
            } catch (refused: Refused) {
                mutable.update { it.copy(refused = refused) }
            } finally {
                mutable.update { it.copy(busy = null) }
            }
        }
    }

    private companion object {
        const val CODE_LENGTH = 6
    }
}
