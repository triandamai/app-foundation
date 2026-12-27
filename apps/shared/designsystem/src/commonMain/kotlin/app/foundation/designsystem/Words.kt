package app.foundation.designsystem

import androidx.compose.runtime.Composable
import app.foundation.designsystem.resources.*
import org.jetbrains.compose.resources.stringResource

/** What to tell someone about a refused request. An unknown reason gets a general text, never the key itself. */
@Composable
fun reasonText(key: String): String = stringResource(
    when (key) {
        "offline" -> Res.string.reason_offline
        "limited" -> Res.string.reason_limited
        "forbidden" -> Res.string.reason_forbidden
        "not_found" -> Res.string.reason_not_found
        "signed_out" -> Res.string.reason_signed_out
        "storage" -> Res.string.reason_storage
        "too_large" -> Res.string.reason_too_large
        "invalid_email" -> Res.string.reason_invalid_email
        "wrong_code" -> Res.string.reason_wrong_code
        "code_expired" -> Res.string.reason_code_expired
        "wrong_credentials" -> Res.string.reason_wrong_credentials
        "account_exists" -> Res.string.reason_account_exists
        "google_failed" -> Res.string.reason_google_failed
        "google_unsure" -> Res.string.reason_google_unsure
        "no_browser" -> Res.string.reason_no_browser
        "no_account" -> Res.string.reason_no_account
        "name_required" -> Res.string.reason_name_required
        "name_too_long" -> Res.string.reason_name_too_long
        "password_too_short" -> Res.string.reason_password_too_short
        "password_too_long" -> Res.string.reason_password_too_long
        "required" -> Res.string.reason_required
        "too_long" -> Res.string.reason_too_long
        "invalid" -> Res.string.reason_invalid
        "title_required" -> Res.string.reason_title_required
        "title_too_long" -> Res.string.reason_title_too_long
        "body_too_long" -> Res.string.reason_body_too_long
        "version_conflict" -> Res.string.reason_version_conflict
        "deleted" -> Res.string.reason_deleted
        "already_member" -> Res.string.reason_already_member
        "last_owner" -> Res.string.reason_last_owner
        else -> Res.string.reason_other
    },
)
