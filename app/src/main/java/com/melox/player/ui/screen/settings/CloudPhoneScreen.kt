package com.melox.player.ui.screen.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.melox.cloud.api.CloudAuthRepository
import com.melox.cloud.api.CloudError
import com.melox.cloud.api.CloudException
import com.melox.player.R
import com.melox.player.ui.component.PageCard as Card
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.theme.MiuixTheme

private const val PHONE_LENGTH = 11
private const val CODE_MIN_LENGTH = 4
private const val CODE_MAX_LENGTH = 6
private const val RESEND_COOLDOWN_SECONDS = 60
private const val COUNTDOWN_TICK_MS = 1_000L

private enum class PhoneOperation {
    SendCode,
    Login,
}

private enum class PhoneLoginError {
    InvalidPhone,
    InvalidCode,
    InvalidInput,
    VerificationFailed,
    VerificationRequired,
    SecurityBlocked,
    RateLimited,
    Network,
    Unavailable,
    Generic,
}

@Composable
internal fun CloudPhoneScreen(
    auth: CloudAuthRepository,
    bottomContentPadding: Dp,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()

    // Phone and verification code are ephemeral UI input: never saved to instance state, logs, or routes.
    var phone by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var operation by remember { mutableStateOf<PhoneOperation?>(null) }
    var error by remember { mutableStateOf<PhoneLoginError?>(null) }
    var failedOperation by remember { mutableStateOf<PhoneOperation?>(null) }
    var resendSeconds by remember { mutableIntStateOf(0) }
    var codeSent by remember { mutableStateOf(false) }

    LaunchedEffect(resendSeconds > 0) {
        if (resendSeconds > 0) {
            while (resendSeconds > 0) {
                delay(COUNTDOWN_TICK_MS)
                resendSeconds -= 1
            }
        }
    }

    val sendCode: () -> Unit = {
        if (operation == null) {
            val currentPhone = phone
            if (!isValidPhone(currentPhone)) {
                error = PhoneLoginError.InvalidPhone
                failedOperation = null
            } else if (resendSeconds == 0) {
                operation = PhoneOperation.SendCode
                error = null
                failedOperation = null
                codeSent = false
                scope.launch {
                    try {
                        auth.sendCode(currentPhone)
                        resendSeconds = RESEND_COOLDOWN_SECONDS
                        codeSent = true
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: CloudException) {
                        error = e.error.toPhoneLoginError()
                        failedOperation = PhoneOperation.SendCode
                    } catch (_: Exception) {
                        error = PhoneLoginError.Generic
                        failedOperation = PhoneOperation.SendCode
                    } finally {
                        operation = null
                    }
                }
            }
        }
    }

    val signIn: () -> Unit = {
        if (operation == null) {
            val currentPhone = phone
            val currentCode = code
            when {
                !isValidPhone(currentPhone) -> {
                    error = PhoneLoginError.InvalidPhone
                    failedOperation = null
                }
                !isValidCode(currentCode) -> {
                    error = PhoneLoginError.InvalidCode
                    failedOperation = null
                }
                else -> {
                    operation = PhoneOperation.Login
                    error = null
                    failedOperation = null
                    scope.launch {
                        try {
                            auth.login(currentPhone, currentCode)
                            code = ""
                            phone = ""
                            codeSent = false
                            onBack()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: CloudException) {
                            error = e.error.toPhoneLoginError()
                            failedOperation = PhoneOperation.Login
                        } catch (_: Exception) {
                            error = PhoneLoginError.Generic
                            failedOperation = PhoneOperation.Login
                        } finally {
                            operation = null
                        }
                    }
                }
            }
        }
    }

    val retry: () -> Unit = {
        if (operation == null) {
            when (failedOperation) {
                PhoneOperation.SendCode -> sendCode()
                PhoneOperation.Login -> signIn()
                null -> Unit
            }
        }
    }

    val busy = operation != null
    val sendCodeLabel = when {
        operation == PhoneOperation.SendCode -> stringResource(R.string.cloud_phone_sending_code)
        resendSeconds > 0 -> stringResource(R.string.cloud_phone_resend_countdown, resendSeconds)
        else -> stringResource(R.string.cloud_phone_send_code)
    }
    val signInLabel = if (operation == PhoneOperation.Login) {
        stringResource(R.string.cloud_phone_signing_in)
    } else {
        stringResource(R.string.cloud_phone_sign_in)
    }

    CloudSettingsPage(
        titleRes = R.string.cloud_phone_title,
        bottomContentPadding = bottomContentPadding,
        onBack = onBack,
    ) {
        item(key = "cloud_phone_form") {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp)
                    .padding(bottom = 12.dp),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = stringResource(R.string.cloud_phone_description),
                        style = MiuixTheme.textStyles.body2,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                    TextField(
                        value = phone,
                        onValueChange = { value ->
                            val filtered = value.filter { it.isDigit() }.take(PHONE_LENGTH)
                            if (filtered != phone) {
                                phone = filtered
                                codeSent = false
                                error = null
                                failedOperation = null
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        label = stringResource(R.string.cloud_phone_number_label),
                        useLabelAsPlaceholder = true,
                        singleLine = true,
                        enabled = !busy,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Phone,
                            imeAction = ImeAction.Next,
                        ),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextField(
                            value = code,
                            onValueChange = { value ->
                                val filtered = value.filter { it.isDigit() }.take(CODE_MAX_LENGTH)
                                if (filtered != code) {
                                    code = filtered
                                    error = null
                                    failedOperation = null
                                }
                            },
                            modifier = Modifier.weight(1f),
                            label = stringResource(R.string.cloud_phone_code_label),
                            useLabelAsPlaceholder = true,
                            singleLine = true,
                            enabled = !busy,
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Number,
                                imeAction = ImeAction.Done,
                            ),
                            keyboardActions = KeyboardActions(onDone = { signIn() }),
                        )
                        Button(
                            onClick = sendCode,
                            enabled = !busy && resendSeconds == 0,
                            colors = ButtonDefaults.buttonColorsPrimary(),
                        ) {
                            Text(text = sendCodeLabel)
                        }
                    }
                    if (codeSent && error == null) {
                        Text(
                            text = stringResource(R.string.cloud_phone_code_sent),
                            style = MiuixTheme.textStyles.body2,
                            color = MiuixTheme.colorScheme.primary,
                        )
                    }
                    val currentError = error
                    if (currentError != null) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = stringResource(currentError.messageRes()),
                                modifier = Modifier.weight(1f),
                                style = MiuixTheme.textStyles.body2,
                                color = MiuixTheme.colorScheme.error,
                            )
                            if (failedOperation != null) {
                                Button(
                                    onClick = retry,
                                    enabled = !busy,
                                    colors = ButtonDefaults.buttonColorsPrimary(),
                                ) {
                                    Text(text = stringResource(R.string.cloud_phone_retry))
                                }
                            }
                        }
                    }
                    Button(
                        onClick = signIn,
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColorsPrimary(),
                    ) {
                        Text(
                            text = signInLabel,
                            modifier = Modifier.fillMaxWidth(),
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        }
    }
}

private fun isValidPhone(phone: String): Boolean =
    phone.length == PHONE_LENGTH &&
        phone[0] == '1' &&
        phone[1] in '3'..'9' &&
        phone.all { it.isDigit() }

private fun isValidCode(code: String): Boolean =
    code.length in CODE_MIN_LENGTH..CODE_MAX_LENGTH && code.all { it.isDigit() }

private fun PhoneLoginError.messageRes(): Int = when (this) {
    PhoneLoginError.InvalidPhone -> R.string.cloud_phone_error_invalid_phone
    PhoneLoginError.InvalidCode -> R.string.cloud_phone_error_invalid_code
    PhoneLoginError.InvalidInput -> R.string.cloud_phone_error_invalid_input
    PhoneLoginError.VerificationFailed -> R.string.cloud_phone_error_verification_failed
    PhoneLoginError.VerificationRequired -> R.string.cloud_phone_error_verification_required
    PhoneLoginError.SecurityBlocked -> R.string.cloud_phone_error_security
    PhoneLoginError.RateLimited -> R.string.cloud_phone_error_rate_limited
    PhoneLoginError.Network -> R.string.cloud_phone_error_network
    PhoneLoginError.Unavailable -> R.string.cloud_phone_error_unavailable
    PhoneLoginError.Generic -> R.string.cloud_phone_error_generic
}

private fun CloudError.toPhoneLoginError(): PhoneLoginError = when (this) {
    CloudError.InvalidInput -> PhoneLoginError.InvalidInput
    CloudError.VerificationFailed -> PhoneLoginError.VerificationFailed
    CloudError.VerificationRequired -> PhoneLoginError.VerificationRequired
    CloudError.SecurityBlocked -> PhoneLoginError.SecurityBlocked
    CloudError.RateLimited -> PhoneLoginError.RateLimited
    CloudError.NetworkError -> PhoneLoginError.Network
    CloudError.Unavailable -> PhoneLoginError.Unavailable
    CloudError.LoginExpired,
    CloudError.StaleSession,
    CloudError.InvalidResponse -> PhoneLoginError.Generic
}
