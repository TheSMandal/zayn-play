package app.netlify.zaynplay.ui.account

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * (Phase 3) Login + Mobile OTP screens; (Phase 5A) the ONLY boot-time
 * authentication interface — the legacy WebView auth overlay was
 * removed and MainActivity shows this Login (Welcome mode) at boot for
 * a signed-out user. Welcome / Login / Signup / OTP, OTP-only sign-in.
 * No Guest anywhere; Google login REMOVED 2026-11-29.
 * The OTP code lives only in the OTP text-field state (audit §3.5).
 */
@Composable
fun LoginScreen(pal: AccountPalette, vm: AccountViewModel, onBack: () -> Unit) {
    val state = vm.uiState.value.login
    val scroll = rememberScrollState()
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(scroll).padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("Zayn Play", color = pal.text, fontSize = 28.sp, fontWeight = FontWeight.Bold)
        Text("Sign in with OTP", color = pal.muted, fontSize = 15.sp)
        Spacer(Modifier.height(24.dp))
        when (state.mode) {
            "signup" -> SignupForm(pal, vm)
            "login" -> LoginForm(pal, vm)
            else -> {
                AccountCard(pal) {
                    Column {
                        Text("Welcome", color = pal.text, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "Sign in to sync your settings, library and progress across devices.",
                            color = pal.muted, fontSize = 14.sp,
                        )
                        Spacer(Modifier.height(16.dp))
                        AccountPrimaryButton(pal, "Log in") {
                            vm.setLoginField(state.copy(mode = "login", error = null))
                        }
                        Spacer(Modifier.height(10.dp))
                        AccountSecondaryButton(pal, "Sign up") {
                            vm.setLoginField(state.copy(mode = "signup", error = null))
                        }
                    }
                }
            }
        }
        ErrorText(pal, state.error)
        if (state.busy) StatusText(pal, "Sending code…")
        Spacer(Modifier.height(16.dp))
        TextButton(onClick = onBack) { Text("Back", color = pal.accentText) }
    }
}

@Composable
private fun LoginForm(pal: AccountPalette, vm: AccountViewModel) {
    val state = vm.uiState.value.login
    var email by remember(state.email) { mutableStateOf(state.email) }
    AccountCard(pal) {
        Column {
            Text("Log in", color = pal.text, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = email, onValueChange = { email = it },
                label = { Text("Email") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(16.dp))
            AccountPrimaryButton(pal, "Send OTP") {
                if (!AccountStrings.validEmail(email.trim())) {
                    vm.setLoginField(state.copy(error = "Please check the email address."))
                    return@AccountPrimaryButton
                }
                vm.setLoginField(state.copy(email = email.trim(), error = null))
                vm.requestOtp(email.trim(), "login", isSignup = false)
            }
            Spacer(Modifier.height(8.dp))
            TextButton(onClick = { vm.setLoginField(state.copy(mode = "signup", error = null)) }) {
                Text("New here? Sign up", color = pal.accentText)
            }
        }
    }
}

@Composable
private fun SignupForm(pal: AccountPalette, vm: AccountViewModel) {
    val state = vm.uiState.value.login
    var name by remember { mutableStateOf(state.name) }
    var email by remember { mutableStateOf(state.email) }
    var mobile by remember { mutableStateOf(state.mobile) }
    var dob by remember { mutableStateOf(state.dob) }
    var sex by remember { mutableStateOf(state.sex) }
    AccountCard(pal) {
        Column {
            Text("Sign up", color = pal.text, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(12.dp))
            // (Phase 5A) Optional signup photo (the HTML signup panel had
            // it first, top): staged in the ViewModel, persisted
            // locally-only at OTP verify — never sent to the server.
            if (state.photo.isBlank()) {
                AccountSecondaryButton(pal, "Add photo (optional)") { vm.requestSignupPhoto() }
                Spacer(Modifier.height(8.dp))
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Photo added ✓", color = pal.text, fontSize = 15.sp)
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = { vm.clearSignupPhoto() }) {
                        Text("Remove", color = pal.accentText)
                    }
                }
                Spacer(Modifier.height(8.dp))
            }
            OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = email, onValueChange = { email = it },
                label = { Text("Email") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = mobile, onValueChange = { mobile = it },
                label = { Text("Mobile number") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Sex: ", color = pal.text, fontSize = 15.sp)
                TextButton(onClick = { sex = "male" }) {
                    Text(if (sex == "male") "● Male" else "○ Male", color = pal.accentText)
                }
                TextButton(onClick = { sex = "female" }) {
                    Text(if (sex == "female") "● Female" else "○ Female", color = pal.accentText)
                }
            }
            OutlinedTextField(
                value = dob, onValueChange = { dob = it },
                label = { Text("Date of birth (DD/MM/YYYY)") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(16.dp))
            AccountPrimaryButton(pal, "Send OTP") {
                // Validation mirrors zpAuthSubmitSignup (HTML:6796-6815):
                // name ≤100, mobile 7–15 digits, DOB DD/MM/YYYY→ISO.
                if (name.trim().isBlank() || name.length > 100) {
                    vm.setLoginField(state.copy(error = "Please enter your name."))
                    return@AccountPrimaryButton
                }
                if (!AccountStrings.validMobile(mobile.trim())) {
                    vm.setLoginField(state.copy(error = "Please enter a valid mobile number."))
                    return@AccountPrimaryButton
                }
                if (AccountStrings.dobToIso(dob).isBlank()) {
                    vm.setLoginField(state.copy(error = "Please enter a valid date of birth (DD / MM / YYYY)."))
                    return@AccountPrimaryButton
                }
                if (!AccountStrings.validEmail(email.trim())) {
                    vm.setLoginField(state.copy(error = "Please check the email address."))
                    return@AccountPrimaryButton
                }
                vm.setLoginField(
                    state.copy(name = name.trim(), email = email.trim(), mobile = mobile.trim(), dob = dob.trim(), sex = sex, error = null),
                )
                vm.requestOtp(email.trim(), "signup", isSignup = true)
            }
            Spacer(Modifier.height(8.dp))
            TextButton(onClick = { vm.setLoginField(state.copy(mode = "login", error = null)) }) {
                Text("Already have an account? Log in", color = pal.accentText)
            }
        }
    }
}

@Composable
fun OtpScreen(pal: AccountPalette, vm: AccountViewModel, onBack: () -> Unit) {
    val otp = vm.uiState.value.otp
    val scroll = rememberScrollState()
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(scroll).padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("Enter OTP", color = pal.text, fontSize = 24.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Text("A 6-digit code was sent to ${otp.email}", color = pal.muted, fontSize = 14.sp)
        Spacer(Modifier.height(24.dp))
        AccountCard(pal) {
            Column {
                OutlinedTextField(
                    value = otp.code,
                    onValueChange = { vm.setOtpCode(it) },
                    label = { Text("6-digit code") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                if (otp.sending) StatusText(pal, "Sending code…")
                if (otp.sent) StatusText(pal, "Code sent — check your email (also check spam).")
                ErrorText(pal, otp.error)
                Spacer(Modifier.height(12.dp))
                // Verify is disabled on failed (audit §3.1) — the user must request again.
                AccountPrimaryButton(
                    pal, if (otp.verifying) "Verifying…" else "Verify",
                    enabled = !otp.failed && !otp.verifying && otp.code.length == 6,
                ) { vm.verifyOtp() }
                Spacer(Modifier.height(10.dp))
                AccountSecondaryButton(pal, "Resend code") { vm.resendOtp() }
            }
        }
        Spacer(Modifier.height(16.dp))
        TextButton(onClick = onBack) { Text("Back", color = pal.accentText) }
    }
}
