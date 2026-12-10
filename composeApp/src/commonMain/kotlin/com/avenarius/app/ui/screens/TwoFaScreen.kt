package com.avenarius.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.avenarius.app.ui.TwoFaFlow
import com.avenarius.app.ui.TwoFaStep
import com.avenarius.app.ui.components.ConfirmAlertDialog
import com.avenarius.app.ui.components.ErrorText
import com.avenarius.app.ui.theme.Spacing

/**
 * Settings → "Пароль для входа": the official client's set-up / change / remove flow
 * for the login password (2FA), one step per [TwoFaStep]. Wording follows the official
 * app's strings.
 */
@Composable
internal fun TwoFaScreen(
    flow: TwoFaFlow,
    busy: Boolean,
    error: String?,
    onBack: () -> Unit,
    onStartSetup: () -> Unit,
    onSubmitPassword: (password: String, repeat: String) -> Unit,
    onSubmitHint: (String) -> Unit,
    onSubmitEmail: (String) -> Unit,
    onSkipEmail: () -> Unit,
    onSubmitEmailCode: (String) -> Unit,
    onCheckPassword: (String) -> Unit,
    onChangePassword: () -> Unit,
    onDisable: () -> Unit,
) {
    Scaffold(
        topBar = { SubPageBar("Пароль для входа", onBack) },
    ) { padding ->
        // Keyed on the step so each step starts with empty fields.
        androidx.compose.runtime.key(flow.step) {
            StepForm(Modifier.padding(padding)) {
                when (flow.step) {
                    TwoFaStep.INTRO -> IntroStep(flow.enabled, busy, error, onStartSetup)
                    TwoFaStep.PASSWORD ->
                        NewPasswordFieldsForm(
                            heading = if (flow.changing) "Придумайте новый пароль" else "Придумайте пароль",
                            headingStyle = MaterialTheme.typography.headlineSmall,
                            busy = busy,
                            error = error,
                            onSubmit = onSubmitPassword,
                        )
                    TwoFaStep.HINT ->
                        PasswordHintForm(
                            headingStyle = MaterialTheme.typography.headlineSmall,
                            blankButtonLabel = "Пропустить",
                            filledButtonLabel = "Продолжить",
                            busy = busy,
                            error = error,
                            onSubmit = onSubmitHint,
                        )
                    TwoFaStep.EMAIL -> EmailStep(busy, error, onSubmitEmail, onSkipEmail)
                    TwoFaStep.EMAIL_CODE ->
                        EmailVerificationCodeForm(
                            email = flow.pendingEmail,
                            headingStyle = MaterialTheme.typography.headlineSmall,
                            busy = busy,
                            error = error,
                            onSubmit = onSubmitEmailCode,
                        )
                    TwoFaStep.DONE_SET ->
                        DoneStep(
                            title = if (flow.changing) "Вы изменили пароль" else "Вы установили пароль",
                            text = "Теперь для входа в профиль каждый раз нужно вводить пароль и код из СМС.",
                            onBack = onBack,
                        )
                    TwoFaStep.CHECK -> CheckStep(flow.hint, busy, error, onCheckPassword)
                    TwoFaStep.MANAGE -> ManageStep(flow, busy, error, onChangePassword, onDisable)
                    TwoFaStep.DONE_REMOVED ->
                        DoneStep(
                            title = "Вы отключили пароль",
                            text = "Для входа понадобится только код из СМС.",
                            onBack = onBack,
                        )
                }
            }
        }
    }
}

@Composable
private fun StepForm(
    modifier: Modifier,
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit,
) {
    Column(
        modifier =
            modifier
                .fillMaxSize()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(Spacing.xl)
                .widthIn(max = 420.dp),
        verticalArrangement = Arrangement.spacedBy(Spacing.m),
        horizontalAlignment = Alignment.Start,
        content = content,
    )
}

@Composable
private fun IntroStep(
    enabled: Boolean?,
    busy: Boolean,
    error: String?,
    onStart: () -> Unit,
) {
    // Only claim "off" once the server has said so; until then the state is unknown.
    Text(
        if (enabled == false) "Отключён" else "Состояние уточняется…",
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Text(
        "Дополнительный пароль для каждого нового входа в Max. Установите его, чтобы ещё сильнее защитить профиль: " +
            "без пароля войти в него с нового устройства будет нельзя.",
        style = MaterialTheme.typography.bodyMedium,
    )
    ErrorText(error)
    BusySubmitButton("Установить пароль", busy, onClick = onStart)
}

@Composable
private fun EmailStep(
    busy: Boolean,
    error: String?,
    onSubmit: (String) -> Unit,
    onSkip: () -> Unit,
) {
    var email by remember { mutableStateOf("") }
    Text("Укажите почту для восстановления пароля", style = MaterialTheme.typography.headlineSmall)
    Text(
        "Только с почтой можно восстановить пароль. Без почты вы можете потерять доступ к профилю, если забудете его.",
        style = MaterialTheme.typography.bodyMedium,
    )
    OutlinedTextField(
        value = email,
        onValueChange = { email = it },
        label = { Text("Email") },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
        modifier = Modifier.fillMaxWidth(),
    )
    ErrorText(error)
    BusySubmitButton("Указать почту", busy, enabled = email.contains('@')) { onSubmit(email) }
    TextButton(onClick = onSkip, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text("Пропустить") }
}

@Composable
private fun CheckStep(
    hint: String?,
    busy: Boolean,
    error: String?,
    onSubmit: (String) -> Unit,
) {
    Text("Включён", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
    Text("Введите пароль для входа", style = MaterialTheme.typography.headlineSmall)
    Text("Чтобы изменить или отключить пароль, сначала подтвердите текущий.", style = MaterialTheme.typography.bodyMedium)
    ExistingPasswordCheckForm(
        hint = hint,
        submitLabel = "Продолжить",
        busy = busy,
        error = error,
        onSubmit = onSubmit,
    )
}

@Composable
private fun ManageStep(
    flow: TwoFaFlow,
    busy: Boolean,
    error: String?,
    onChangePassword: () -> Unit,
    onDisable: () -> Unit,
) {
    var confirmDisable by remember { mutableStateOf(false) }
    if (confirmDisable) {
        ConfirmAlertDialog(
            onDismiss = { confirmDisable = false },
            title = "Хотите отключить пароль для входа?",
            text = "Для входа понадобится только код из СМС.",
            confirmLabel = "Отключить пароль",
            dismissLabel = "Оставить пароль",
            onConfirm = onDisable,
            confirmColor = MaterialTheme.colorScheme.primary,
        )
    }
    Text("Ваш профиль дополнительно защищён", style = MaterialTheme.typography.headlineSmall)
    Text(
        "Теперь для входа в профиль каждый раз нужно вводить пароль и код из СМС.",
        style = MaterialTheme.typography.bodyMedium,
    )
    Text(
        if (flow.email != null) "Почта для восстановления: ${flow.email}" else "Почта для восстановления не указана",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    ErrorText(error)
    BusySubmitButton("Изменить пароль", busy, onClick = onChangePassword)
    OutlinedButton(onClick = { confirmDisable = true }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
        Text("Отключить пароль", color = MaterialTheme.colorScheme.error)
    }
}

@Composable
private fun DoneStep(
    title: String,
    text: String,
    onBack: () -> Unit,
) {
    Text(title, style = MaterialTheme.typography.headlineSmall)
    Text(text, style = MaterialTheme.typography.bodyMedium)
    BusySubmitButton("Готово", busy = false, onClick = onBack)
}
