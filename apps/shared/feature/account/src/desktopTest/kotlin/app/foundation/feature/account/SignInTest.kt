@file:OptIn(ExperimentalTestApi::class)

package app.foundation.feature.account

import androidx.compose.runtime.remember
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import app.foundation.driver.Refused
import app.foundation.proto.accounts.CodeSent
import app.foundation.proto.accounts.ResetPasswordRequest
import app.foundation.proto.accounts.SendCodeRequest
import app.foundation.proto.accounts.Session
import app.foundation.proto.accounts.SignInWithCodeRequest
import app.foundation.proto.accounts.SignInWithPasswordRequest
import app.foundation.proto.accounts.SignUpRequest
import app.foundation.testing.FakeServer
import app.foundation.testing.pictures
import app.foundation.testing.screenTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SignInTest {
    private val server = FakeServer().apply {
        on<SendCodeRequest>("accounts/SendCode") { CodeSent(expires_in_seconds = 600, next_code_in_seconds = 60) }
        on<SignInWithPasswordRequest>("accounts/SignInWithPassword") { Session() }
        on<SignInWithCodeRequest>("accounts/SignInWithCode") { Session() }
        on<SignUpRequest>("accounts/SignUp") { Session() }
        on<ResetPasswordRequest>("accounts/ResetPassword") { Session() }
    }

    private fun test(language: String = "en", steps: ComposeUiTest.() -> Unit) {
        val model = SignInModel(server.driver)
        screenTest(language = language, screen = { SignInScreen(model) }, test = steps)
    }

    private fun ComposeUiTest.field(label: String) = onNode(hasSetTextAction() and hasContentDescription(label))
    private fun ComposeUiTest.press(text: String) = onNode(hasClickAction() and hasText(text)).performClick()

    @Test
    fun `signs in with a password`() = test {
        field("Email").performTextInput("ayu@example.com")
        field("Password").performTextInput("correct horse")
        press("Sign in")
        waitForIdle()
        val asked = server.asked<SignInWithPasswordRequest>().single()
        assertEquals("ayu@example.com" to "correct horse", asked.email to asked.password)
        assertEquals("macos", asked.device?.platform)
    }

    @Test
    fun `a mistake is shown at its field, which gets the focus`() {
        server.on<SignInWithPasswordRequest>("accounts/SignInWithPassword") {
            throw Refused("wrong_credentials", mapOf("field" to "password"))
        }
        test {
            press("Sign in")
            onNodeWithText("The email or password isn't right. Try again, or get a code by email.").assertIsDisplayed()
            field("Password").assertIsFocused().performTextInput("x")
            onNodeWithText("The email or password isn't right. Try again, or get a code by email.").assertDoesNotExist()
        }
    }

    @Test
    fun `a problem without a field is shown too, never as its key`() {
        server.on<SendCodeRequest>("accounts/SendCode") { throw Refused("something_new") }
        test {
            press("Email me a code")
            onNodeWithText("Something went wrong. Try again in a moment.").assertIsDisplayed()
            onNodeWithText("something_new", substring = true).assertDoesNotExist()
        }
    }

    @Test
    fun `creates an account`() = test(language = "id") {
        press("Buat akun")
        field("Email").performTextInput("ayu@example.com")
        press("Kirim kode")
        waitForIdle()
        assertEquals("id", server.asked<SendCodeRequest>().single().language)
        field("Kode").performTextInput("12a3456789")
        field("Namamu").performTextInput("Ayu")
        press("Buat akun")
        waitForIdle()
        val asked = server.asked<SignUpRequest>().single()
        assertEquals("123456" to "Ayu", asked.code to asked.name)
        assertNull(asked.password, "it is optional")
    }

    @Test
    fun `creating an account that exists signs in instead`() {
        server.on<SignUpRequest>("accounts/SignUp") { throw Refused("account_exists") }
        test {
            press("Create account")
            field("Email").performTextInput("ayu@example.com")
            press("Send code")
            field("Code").performTextInput("123456")
            press("Create account")
            waitForIdle()
            assertEquals("123456", server.asked<SignInWithCodeRequest>().single().code)
        }
    }

    @Test
    fun `signing in without an account asks for a name and keeps the code`() {
        server.on<SignInWithCodeRequest>("accounts/SignInWithCode") { throw Refused("no_account") }
        test {
            field("Email").performTextInput("ayu@example.com")
            press("Email me a code")
            field("Code").performTextInput("123456")
            press("Sign in")
            field("Your name").performTextInput("Ayu")
            press("Create account")
            waitForIdle()
            assertEquals("123456", server.asked<SignUpRequest>().single().code)
        }
    }

    @Test
    fun `resets a password`() = test {
        field("Email").performTextInput("ayu@example.com")
        press("Forgot your password?")
        field("Code").performTextInput("123456")
        field("New password").performTextInput("another horse")
        press("Save and sign in")
        waitForIdle()
        assertEquals("another horse", server.asked<ResetPasswordRequest>().single().new_password)
    }

    @Test
    fun `pictures of every step`() {
        pictures("sign-in", screen = { SignInScreen(remember { SignInModel(server.driver) }) })
        server.on<SignUpRequest>("accounts/SignUp") { throw Refused("wrong_code", mapOf("field" to "code")) }
        pictures("sign-up-code", language = "id", screen = { SignInScreen(remember { SignInModel(server.driver) }) }) {
            press("Buat akun")
            field("Email").performTextInput("ayu.lestari@example.com")
            press("Kirim kode")
            field("Kode").performTextInput("123456")
            press("Buat akun")
        }
    }
}
