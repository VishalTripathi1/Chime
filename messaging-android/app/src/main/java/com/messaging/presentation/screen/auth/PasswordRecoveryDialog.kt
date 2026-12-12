package com.messaging.presentation.screen.auth

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel

@Composable
fun PasswordRecoveryDialog(onDismiss: () -> Unit, viewModel: PasswordRecoveryViewModel = hiltViewModel()) {
    val state by viewModel.uiState.collectAsState()
    var email by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
    var code by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    fun close() { viewModel.clear(); onDismiss() }
    AlertDialog(
        onDismissRequest = { if (!state.busy) close() },
        title = { Text(if (state.done) "Password updated" else "Reset password") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (!state.done) {
                    Text("Use the email address you registered with Chime.")
                    OutlinedTextField(email, { email = it }, label = { Text("Email") }, singleLine = true,
                        enabled = !state.busy && !state.codeRequested, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email))
                    if (state.codeRequested) {
                        Text("If this email is registered with Chime, a reset code will arrive shortly. No email? Check your spam folder or edit your email address.")
                        TextButton(onClick = {
                            viewModel.clear()
                            code = ""
                            password = ""
                            confirm = ""
                        }, enabled = !state.busy) { Text("Edit email") }
                        OutlinedTextField(code, { code = it.filter(Char::isDigit).take(8) }, label = { Text("8-digit code") },
                            singleLine = true, enabled = !state.busy, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                        OutlinedTextField(password, { password = it }, label = { Text("New password") }, singleLine = true,
                            enabled = !state.busy, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
                        OutlinedTextField(confirm, { confirm = it }, label = { Text("Confirm password") }, singleLine = true,
                            enabled = !state.busy, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
                        Text("Use 8–64 characters. Changing your password signs out existing sessions.")
                        TextButton(onClick = { viewModel.submit(email) }, enabled = !state.busy) { Text("Resend code (wait at least 60 seconds)") }
                    }
                }
                if (state.message.isNotBlank()) Text(state.message)
                if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (state.done) close()
                else if (state.codeRequested) viewModel.submit(email, code, password)
                else viewModel.submit(email)
            }, enabled = !state.busy && (state.done || if (state.codeRequested) code.length == 8 && password.length in 8..64 && password == confirm else android.util.Patterns.EMAIL_ADDRESS.matcher(email.trim()).matches())) {
                Text(if (state.done) "Back to sign in" else if (state.codeRequested) "Update password" else "Send code")
            }
        },
        dismissButton = { if (!state.done) TextButton(onClick = ::close, enabled = !state.busy) { Text("Cancel") } }
    )
}
