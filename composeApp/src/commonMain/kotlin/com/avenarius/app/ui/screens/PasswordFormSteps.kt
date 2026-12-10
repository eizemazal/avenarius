package com.avenarius.app.ui.screens

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import com.avenarius.app.ui.components.ErrorText
import com.avenarius.app.ui.components.SmallSpinner

/** Full-width primary action button that shows [SmallSpinner] and disables clicks while [busy]. */
@Composable
internal fun BusySubmitButton(
    label: String,
    busy: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Button(
        onClick = onClick,
        enabled = !busy && enabled,
        modifier = Modifier.fillMaxWidth(),
    ) {
        if (busy) SmallSpinner() else Text(label)
    }
}

/** Shared new-password + repeat-password step used by both password recovery and 2FA setup. */
@Composable
internal fun NewPasswordFieldsForm(
    heading: String,
    headingStyle: TextStyle,
    busy: Boolean,
    error: String?,
    onSubmit: (password: String, repeat: String) -> Unit,
) {
    var password by remember { mutableStateOf("") }
    var repeat by remember { mutableStateOf("") }
    Text(heading, style = headingStyle)
    OutlinedTextField(
        value = password,
        onValueChange = { password = it },
        label = { Text("Пароль") },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedTextField(
        value = repeat,
        onValueChange = { repeat = it },
        label = { Text("Повторите пароль") },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        isError = repeat.isNotEmpty() && repeat != password,
        modifier = Modifier.fillMaxWidth(),
    )
    ErrorText(error)
    BusySubmitButton(
        label = "Продолжить",
        busy = busy,
        enabled = password.isNotEmpty() && repeat.isNotEmpty(),
    ) {
        onSubmit(password, repeat)
    }
}

/** Shared optional password-hint step used by both password recovery and 2FA setup. */
@Composable
internal fun PasswordHintForm(
    headingStyle: TextStyle,
    blankButtonLabel: String,
    filledButtonLabel: String,
    busy: Boolean,
    error: String?,
    onSubmit: (String) -> Unit,
) {
    var hint by remember { mutableStateOf("") }
    Text("Подсказка (необязательно)", style = headingStyle)
    Text(
        "Она поможет вспомнить пароль. Подсказка не должна совпадать с паролем.",
        style = MaterialTheme.typography.bodyMedium,
    )
    OutlinedTextField(
        value = hint,
        onValueChange = { hint = it },
        label = { Text("Введите подсказку") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    ErrorText(error)
    BusySubmitButton(
        label = if (hint.isBlank()) blankButtonLabel else filledButtonLabel,
        busy = busy,
    ) {
        onSubmit(hint)
    }
}

/** Shared email verification code input step used by both password recovery and 2FA setup. */
@Composable
internal fun EmailVerificationCodeForm(
    email: String?,
    headingStyle: TextStyle,
    busy: Boolean,
    error: String?,
    maxLength: Int? = null,
    onSubmit: (String) -> Unit,
) {
    var code by remember { mutableStateOf("") }
    Text("Какой код пришёл на почту?", style = headingStyle)
    Text("Проверьте почту ${email ?: ""}".trim(), style = MaterialTheme.typography.bodyMedium)
    OutlinedTextField(
        value = code,
        onValueChange = { raw ->
            val filtered = raw.filter(Char::isLetterOrDigit)
            code = if (maxLength != null) filtered.take(maxLength) else filtered
        },
        label = { Text("Код") },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
        modifier = Modifier.fillMaxWidth(),
    )
    ErrorText(error)
    BusySubmitButton(
        label = "Продолжить",
        busy = busy,
        enabled = code.isNotEmpty(),
    ) {
        onSubmit(code)
    }
}

/** Shared existing-password verification field + optional hint + busy submit button. */
@Composable
internal fun ExistingPasswordCheckForm(
    hint: String?,
    submitLabel: String,
    busy: Boolean,
    error: String?,
    onSubmit: (String) -> Unit,
) {
    var password by remember { mutableStateOf("") }
    if (!hint.isNullOrBlank()) {
        Text(
            "Подсказка: $hint",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    OutlinedTextField(
        value = password,
        onValueChange = { password = it },
        label = { Text("Пароль") },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        modifier = Modifier.fillMaxWidth(),
    )
    ErrorText(error)
    BusySubmitButton(
        label = submitLabel,
        busy = busy,
        enabled = password.isNotEmpty(),
    ) {
        onSubmit(password)
    }
}
