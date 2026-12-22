package com.wildguard.app.account

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import java.io.IOException

private val LocalAccount = compositionLocalOf<AccountState> { error("Missing WildGuard account host") }

private class AccountState(context: Context, private val scope: CoroutineScope) {
    private val prefs = context.getSharedPreferences("wg_intro", Context.MODE_PRIVATE)
    private val vault = TokenVault(context)
    var screen by mutableStateOf(if (prefs.getBoolean("seen", false)) "" else "welcome")
    var member by mutableStateOf<Member?>(null)
    var email by mutableStateOf("")
    var note by mutableStateOf("")
    var busy by mutableStateOf(false)
    private var recovery: Member? = null
    var resendAfter by mutableStateOf(0L)
        private set

    private fun startCooldown() {
        resendAfter = android.os.SystemClock.elapsedRealtime() + 60_000L
    }

    fun resendCode() {
        if (busy || android.os.SystemClock.elapsedRealtime() < resendAfter) return
        val address = email.trim()
        if (!android.util.Patterns.EMAIL_ADDRESS.matcher(address).matches()) {
            note = "Enter a valid email first."
            return
        }
        val reset = screen == "recover"
        if (!reset && screen != "verify") return
        runTask {
            if (reset) AccountApi.recover(address) else AccountApi.resend(address)
            startCooldown()
            note = "Request accepted. Check your inbox and spam folder for the latest code."
        }
    }
    private var job: Job? = null
    private var generation = 0
    fun show(where: String) {
        if (where != "new") recovery = null
        screen = where
        note = ""
    }
    fun close() {
        generation++
        job?.cancel()
        busy = false
        email = ""
        prefs.edit().putBoolean("seen", true).apply()
        show("")
    }
    fun runTask(block: suspend () -> Unit) {
        if (busy) return
        val id = ++generation
        busy = true
        note = ""
        job = scope.launch {
            try { block() }
            catch (e: CancellationException) { throw e }
            catch (e: AccountError) { note = e.message.orEmpty() }
            catch (_: IOException) { note = "Cannot reach the account service. You can still use WildGuard offline." }
            catch (_: Exception) { note = "Account unavailable. Retry or continue without signing in." }
            finally { if (generation == id) busy = false }
        }
    }
    private suspend fun keep(m: Member) {
        withContext(Dispatchers.IO) { vault.save(m.refresh) }
        member = m
        email = m.email
    }
    private suspend fun signedIn(m: Member) {
        keep(m)
        prefs.edit().putBoolean("seen", true).apply()
        show("profile")
    }
    fun restore() = runTask {
        val token = withContext(Dispatchers.IO) { vault.load() } ?: return@runTask
        try { keep(AccountApi.renew(token)) }
        catch (e: AccountError) {
            if (e.status in listOf(400,401,403)) withContext(Dispatchers.IO) { vault.clear() }
            throw e
        }
    }
    fun submit(name: String, pass: String, code: String) = runTask {
        email = email.trim()
        when (screen) {
            "login" -> signedIn(AccountApi.login(email, pass))
            "signup" -> {
                val result = AccountApi.signup(email, pass, name.trim())
                if (result != null) signedIn(result) else { startCooldown(); show("verify") }
            }
            "verify" -> signedIn(AccountApi.verify(email, code.trim(), false))
            "forgot" -> { AccountApi.recover(email); startCooldown(); show("recover") }
            "recover" -> { val m = AccountApi.verify(email, code.trim(), true); show("new"); recovery = m }
            "new" -> {
                val m = recovery ?: error("Expired reset")
                AccountApi.password(m, pass)
                runCatching { AccountApi.logout(m) }
                currentCoroutineContext().ensureActive()
                show("login")
                note = "Password changed. Sign in with your new password."
            }
            "profile" -> {
                val old = member ?: return@runTask
                if (old.expiry < System.currentTimeMillis() + 60000) keep(AccountApi.renew(old.refresh))
                member = AccountApi.rename(member ?: return@runTask, name.trim())
                note = "Profile saved."
            }
        }
    }
    fun signOut() = runTask {
        val m = member ?: return@runTask
        withContext(Dispatchers.IO) { vault.clear() }
        member = null
        email = ""
        val revoked = runCatching { AccountApi.logout(m) }.isSuccess
        currentCoroutineContext().ensureActive()
        show("login")
        note = if (revoked) "Signed out on this device." else "Signed out locally. Server sign-out could not be confirmed."
    }
}

@Composable
internal fun AccountSettingsRow() {
    val state = LocalAccount.current
    val m = state.member
    Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.fillMaxWidth().padding(top = 16.dp).clickable {
            state.show(if (m == null) "login" else "profile")
        }) {
        Column(Modifier.padding(18.dp)) {
            Text(m?.name?.ifBlank { "My profile" } ?: "Sign in or create account", style = MaterialTheme.typography.titleMedium)
            Text(m?.email ?: if (state.busy) "Checking account…" else "Optional · Detection works without an account",
                style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
internal fun AccountHost(content: @Composable () -> Unit) {
    val ctx = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val state = remember(ctx) { AccountState(ctx, scope) }
    LaunchedEffect(state) { state.restore() }
    CompositionLocalProvider(LocalAccount provides state) {
        // Keep the existing navigation state only while the normal app is visible.
        if (state.screen.isEmpty()) content()
        else MaterialTheme(colorScheme = darkColorScheme(
            background = Color(0xFF091713), surface = Color(0xFF10231C),
            primary = Color(0xFF57E3AB), onPrimary = Color(0xFF003826),
            onBackground = Color(0xFFF1F7F4), onSurface = Color(0xFFF1F7F4)
        )) {
            key(state.screen) { AccountPage(state) }
        }
    }
}

@Composable
private fun AccountPage(state: AccountState) {
    val mode = state.screen
    val m = state.member
    var name by remember { mutableStateOf(m?.name.orEmpty()) }
    var pass by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var visible by remember { mutableStateOf(false) }
    val busy = state.busy
    val passwordMode = mode in listOf("login","signup","new")
    val newPassword = mode in listOf("signup","new")
    val usesEmail = mode in listOf("signup","login","forgot","verify","recover")
    val isCode = mode == "verify" || mode == "recover"
    val title = when (mode) {
        "welcome" -> "WildGuard"
        "setup" -> "Before your first trip"
        "login" -> "Welcome back"
        "signup" -> "Create an account"
        "verify" -> "Verify your email"
        "forgot" -> "Reset your password"
        "recover" -> "Check your email"
        "new" -> "Choose a new password"
        else -> "Your profile"
    }
    val button = when (mode) {
        "login" -> "Sign in"
        "signup" -> "Create account"
        "verify","recover" -> "Verify code"
        "forgot" -> "Send reset code"
        "new" -> "Update password"
        else -> "Save profile"
    }
    val back = {
        when (mode) {
            "setup" -> state.show("welcome")
            "signup","forgot","recover","verify","new" -> state.show("login")
            else -> state.close()
        }
    }
    BackHandler { if (!busy) back() }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding().verticalScroll(rememberScrollState())
            .padding(horizontal = 26.dp, vertical = 28.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            if (mode != "welcome") TextButton(onClick = back, enabled = !busy) {
                Text(if (mode == "profile" || mode == "login") "‹  WildGuard" else "‹  Back")
            }
            Text(title, style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
            if (mode == "welcome" || mode == "setup") {
                if (mode == "welcome") {
                    Text("Wildlife alerts while your map stays open.", style = MaterialTheme.typography.titleLarge)
                    Text("Use your rear camera to spot animals and review encounters after your trip. Detection runs on this device.")
                    Button(onClick = { state.show("setup") }, modifier = Modifier.fillMaxWidth()) { Text("Get started") }
                } else {
                    Text("Mount the phone", color = MaterialTheme.colorScheme.primary)
                    Text("Set up while parked. Keep the rear camera unobstructed and check the preview before starting.")
                    Text("Check alerts", color = MaterialTheme.colorScheme.primary)
                    Text("Allow camera access and notifications. Use Settings to test speech. Location is optional for each trip.")
                    Text("Know the limits", color = MaterialTheme.colorScheme.primary)
                    Text("The prototype can miss or misidentify animals. It does not measure stopping distance. Stay attentive and never rely on alerts.")
                    Button(onClick = { state.close() }, modifier = Modifier.fillMaxWidth()) { Text("Continue as guest") }
                }
                OutlinedButton(enabled = !busy, onClick = { state.show("login") }, modifier = Modifier.fillMaxWidth()) { Text("Sign in") }
                TextButton(enabled = !busy, onClick = { state.show("signup") }) { Text("Create account") }
            } else {
                if (isCode) Text("Enter the one-time code sent to your email, if eligible. Check spam too.")
                if (mode == "profile") Text(m?.email.orEmpty())
                if (mode == "signup" || mode == "profile") {
                    OutlinedTextField(name, { name = it.take(60) }, Modifier.fillMaxWidth(),
                        enabled = !busy, label = { Text("Display name") }, singleLine = true)
                }
                if (usesEmail) OutlinedTextField(state.email, { if (isCode && state.email != it.trim()) code = ""; state.email = it.trim() }, Modifier.fillMaxWidth(),
                    enabled = !busy, label = { Text("Email address") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email))
                if (isCode) Text(
                    if (mode == "recover") "Enter the latest password reset code for this email. A sign-up code will not work."
                    else "Enter the latest sign-up code for this email. Check your spam folder if needed.",
                    style = MaterialTheme.typography.bodySmall)
                if (isCode) OutlinedTextField(code, { code = it.filter { ch -> ch.isDigit() }.take(12) },
                    Modifier.fillMaxWidth(), enabled = !busy, singleLine = true, label = { Text("Email code") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword))
                if (passwordMode) {
                    val mask = if (visible) VisualTransformation.None else PasswordVisualTransformation()
                    OutlinedTextField(pass, { pass = it }, Modifier.fillMaxWidth(), enabled = !busy,
                        label = { Text("Password") }, singleLine = true, visualTransformation = mask,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        trailingIcon = { TextButton(onClick = { visible = !visible }) { Text(if (visible) "Hide" else "Show") } })
                    if (newPassword) {
                        OutlinedTextField(confirm, { confirm = it }, Modifier.fillMaxWidth(), enabled = !busy,
                            label = { Text("Confirm password") }, singleLine = true, visualTransformation = mask,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
                        Text("Use at least 8 characters.", style = MaterialTheme.typography.bodySmall)
                    }
                }
                if (mode in listOf("signup","profile","login")) Text(
                    "Supabase stores your account and display name. History and locations stay on this device and are shared by its users. Sign-out does not erase them.",
                    style = MaterialTheme.typography.bodyMedium)
                if (state.note.isNotBlank()) Text(state.note, color = MaterialTheme.colorScheme.primary)
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                Button(enabled = !busy, modifier = Modifier.fillMaxWidth(), onClick = {
                    val error = when {
                        usesEmail && !android.util.Patterns.EMAIL_ADDRESS.matcher(state.email).matches() -> "Enter a valid email."
                        mode in listOf("signup","profile") && name.isBlank() -> "Enter a display name."
                        passwordMode && pass.isEmpty() -> "Enter your password."
                        newPassword && pass.length < 8 -> "Use at least 8 characters."
                        newPassword && pass != confirm -> "Passwords do not match."
                        isCode && code.isBlank() -> "Enter the email code."
                        else -> null
                    }
                    if (error != null) state.note = error else state.submit(name, pass, code)
                }) { Text(button) }
                if (mode == "login") {
                    TextButton(enabled = !busy, onClick = { state.show("forgot") }) { Text("Forgot password?") }
                    TextButton(enabled = !busy, onClick = { state.show("signup") }) { Text("Create account") }
                    TextButton(enabled = !busy, onClick = { state.show("verify") }) { Text("Enter sign-up code") }
                    TextButton(enabled = !busy, onClick = { state.show("recover") }) { Text("Enter reset code") }
                }
                if (isCode) {
                    val deadline = state.resendAfter
                    var now by remember(deadline) { mutableStateOf(android.os.SystemClock.elapsedRealtime()) }
                    LaunchedEffect(deadline) {
                        while (now < deadline) {
                            delay(500L)
                            now = android.os.SystemClock.elapsedRealtime()
                        }
                    }
                    val seconds = (deadline - now + 999L).coerceAtLeast(0L) / 1000L
                    TextButton(enabled = !busy && seconds == 0L, onClick = {
                        code = ""
                        state.resendCode()
                    }) {
                        Text(if (seconds > 0) "Resend in ${seconds}s"
                            else if (mode == "recover") "Resend reset code" else "Resend sign-up code")
                    }
                }
                if (mode == "profile") {
                    OutlinedButton(enabled = !busy, onClick = { state.close() }, modifier = Modifier.fillMaxWidth()) { Text("Open WildGuard") }
                    TextButton(enabled = !busy, onClick = { state.signOut() }) { Text("Sign out") }
                } else TextButton(enabled = !busy, onClick = { state.close() }) { Text("Continue as guest") }
            }
        }
    }
}

@Composable
internal fun dashboardName(): String = LocalAccount.current.member?.name.orEmpty()
