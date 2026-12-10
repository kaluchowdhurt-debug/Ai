package com.example.device

import android.Manifest
import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.ContactsContract.CommonDataKinds.Email
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.telephony.PhoneNumberUtils
import android.telephony.SmsManager
import android.telephony.TelephonyManager
import android.util.Base64
import androidx.core.content.ContextCompat
import java.util.UUID
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

internal enum class CommunicationChannel { PHONE, SMS, WHATSAPP, EMAIL }

/** Tokens are entered directly in the settings dialog and are held for the current process only. */
internal object CommunicationAccounts {
    var gmailToken = ""
        private set
    var whatsAppSender = ""
        private set
    var whatsAppToken = ""
        private set

    fun configure(gmail: String, sender: String, whatsApp: String) {
        gmailToken = gmail
        whatsAppSender = sender
        whatsAppToken = whatsApp
    }
}

internal object JarvisCommunication {
    private val emailPattern = Regex("""[A-Za-z0-9.!#$%&'*+/=?^_`{|}~-]+@[A-Za-z0-9-]+(?:\.[A-Za-z0-9-]+)+""")
    private val jsonType = "application/json".toMediaType()

    data class Preparation(val action: AgentToolAction, val issue: ToolExecutionResult? = null)

    private data class Contact(val name: String, val address: String)

    fun channel(tool: String): CommunicationChannel? = when (tool) {
        "phone.call" -> CommunicationChannel.PHONE
        "sms.send" -> CommunicationChannel.SMS
        "whatsapp.send" -> CommunicationChannel.WHATSAPP
        "email.send" -> CommunicationChannel.EMAIL
        else -> null
    }

    suspend fun prepare(context: Context, action: AgentToolAction): Preparation {
        val channel = channel(action.tool) ?: return Preparation(action)
        val recipient = action.param("recipient", "number", "phone", "contact", "to", "name")
        if (recipient.isBlank()) return Preparation(action, action.needsConfirmation("Specify the intended recipient."))
        val message = action.params["message"] ?: action.params["body"] ?: action.params["text"]
        val subject = action.params["subject"].orEmpty()
        if (channel != CommunicationChannel.PHONE && (message.isNullOrBlank() || message.length > 4000)) {
            return Preparation(action, action.needsConfirmation("Provide a message of 1–4,000 characters."))
        }
        if (subject.length > 200 || '\r' in subject || '\n' in subject) {
            return Preparation(action, action.failed("The email subject must be on one line and at most 200 characters."))
        }

        val email = channel == CommunicationChannel.EMAIL
        val explicit = if (email) emailPattern.matches(recipient) else JarvisCommands.isPhone(recipient)
        val setting = if (email) "email address" else "phone number"
        val resolved = if (explicit) Contact("", recipient) else {
            if (!context.hasPermission(Manifest.permission.READ_CONTACTS)) {
                return Preparation(action, action.permission("Grant Contacts access in JARVIS settings, or specify the $setting."))
            }
            val contacts = withContext(Dispatchers.IO) { query(context, recipient, email, exact = true) }
                .distinctBy { if (email) it.address.lowercase() else PhoneNumberUtils.normalizeNumber(it.address) }
            if (contacts.size != 1) {
                return Preparation(action, action.needsConfirmation(
                    if (contacts.isEmpty()) "No exact contact match for “$recipient”. Give the $setting or full contact name."
                    else "“$recipient” has multiple matches. Give the exact $setting."
                ))
            }
            contacts.single()
        }
        val address = if (email) resolved.address else PhoneNumberUtils.normalizeNumber(resolved.address)
        if (email && !emailPattern.matches(address) || !email && !JarvisCommands.isPhone(address)) {
            return Preparation(action, action.failed("The selected contact has an invalid $setting."))
        }
        val params = buildMap {
            put("recipient", address)
            if (resolved.name.isNotBlank()) put("contact", resolved.name)
            if (message != null) put("message", message)
            if (email) put("subject", subject)
        }
        return Preparation(action.copy(params = params))
    }

    suspend fun search(context: Context, action: AgentToolAction): ToolExecutionResult {
        val name = action.param("name", "query")
        if (name.isBlank()) return action.failed("Specify the contact name to search.")
        if (!context.hasPermission(Manifest.permission.READ_CONTACTS)) return action.permission("Grant Contacts access in JARVIS settings.")
        val matches = withContext(Dispatchers.IO) {
            (query(context, name, email = false, exact = false) + query(context, name, email = true, exact = false))
                .distinct()
        }
        val data = matches.take(20).joinToString("\n") { "${it.name} · ${it.address}" }
        return action.completed(if (matches.isEmpty()) "No contacts matched." else "Found matching contact details.", data)
    }

    private fun query(context: Context, name: String, email: Boolean, exact: Boolean): List<Contact> {
        val column = if (email) Email.ADDRESS else Phone.NUMBER
        val nameColumn = Phone.DISPLAY_NAME
        val selection = if (exact) "$nameColumn = ? COLLATE NOCASE" else "$nameColumn LIKE ? ESCAPE '\\'"
        val bind = if (exact) name else "%${name.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")}%"
        val uri = if (email) Email.CONTENT_URI else Phone.CONTENT_URI
        return buildList {
            context.contentResolver.query(uri, arrayOf(nameColumn, column), selection, arrayOf(bind), null)
                ?.use { cursor ->
                    while (size < 30 && cursor.moveToNext()) {
                        val display = cursor.getString(0).orEmpty()
                        val value = cursor.getString(1).orEmpty()
                        if (value.isNotBlank()) add(Contact(display, value))
                    }
                }
        }
    }

    suspend fun execute(context: Context, action: AgentToolAction): ToolExecutionResult {
        val to = action.param("recipient")
        val message = action.params["message"].orEmpty()
        return when (channel(action.tool)) {
            CommunicationChannel.PHONE -> call(context, action, to)
            CommunicationChannel.SMS -> sms(context, action, to, message)
            CommunicationChannel.WHATSAPP -> whatsApp(context, action, to, message)
            CommunicationChannel.EMAIL -> email(context, action, to, message)
            null -> action.unavailable("Communication integration is unavailable.")
        }
    }

    private fun launch(context: Context, intent: Intent, action: AgentToolAction, detail: String): ToolExecutionResult {
        return try {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            action.needsConfirmation(detail)
        } catch (_: android.content.ActivityNotFoundException) {
            action.unavailable("An installed app for ${action.label.lowercase()} is required.")
        }
    }

    @Suppress("DEPRECATION")
    private fun call(context: Context, action: AgentToolAction, number: String): ToolExecutionResult {
        if (!JarvisCommands.isPhone(number)) return action.failed("A valid phone number is required.")
        val emergency = if (Build.VERSION.SDK_INT >= 29) {
            runCatching { context.getSystemService(TelephonyManager::class.java)?.isEmergencyNumber(number) == true }
                .getOrElse { PhoneNumberUtils.isEmergencyNumber(number) }
        } else PhoneNumberUtils.isEmergencyNumber(number)
        if (emergency) return action.unavailable("Dial emergency services directly in the Phone app.")
        val uri = Uri.fromParts("tel", number, null)
        if (!context.hasPermission(Manifest.permission.CALL_PHONE)) {
            return launch(context, Intent(Intent.ACTION_DIAL, uri), action, "Android opened the dialer for $number. Tap Call to confirm.")
        }
        return try {
            context.startActivity(Intent(Intent.ACTION_CALL, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            action.completed("Android accepted the call request for $number.")
        } catch (_: android.content.ActivityNotFoundException) {
            action.unavailable("This device needs an Android Phone app and active calling service.")
        }
    }

    @Suppress("DEPRECATION")
    private suspend fun sms(context: Context, action: AgentToolAction, to: String, message: String): ToolExecutionResult {
        if (!JarvisCommands.isPhone(to) || message.isBlank()) return action.failed("A phone number and message are required.")
        if (!context.hasPermission(Manifest.permission.SEND_SMS)) {
            return launch(
                context, Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", to, null)).putExtra("sms_body", message),
                action, "Android opened the SMS composer. Review the message and tap Send."
            )
        }
        if (!context.packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY)) {
            return action.unavailable("Direct SMS needs a device with Android telephony and an active SIM.")
        }
        val manager = if (Build.VERSION.SDK_INT >= 31) context.getSystemService(SmsManager::class.java) else SmsManager.getDefault()
        if (manager == null) return action.unavailable("Android SMS service is unavailable.")
        val parts = manager.divideMessage(message)
        val receipts = withTimeoutOrNull(30_000) { sendSms(context, manager, to, parts) }
        return when {
            receipts == null -> action.failed("Android did not confirm every SMS part. Check the Messages app before sending again.")
            receipts.all { it == Activity.RESULT_OK } -> action.completed("Android reported that all SMS parts were sent to $to.")
            else -> action.failed("Android reported an SMS send error. Check the Messages app before sending again.")
        }
    }

    private suspend fun sendSms(context: Context, manager: SmsManager, to: String, parts: ArrayList<String>): List<Int> =
        suspendCancellableCoroutine { continuation ->
            val name = "${context.packageName}.SMS_SENT.${UUID.randomUUID()}"
            val received = mutableMapOf<Int, Int>()
            var intents = emptyList<PendingIntent>()
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context?, intent: Intent) {
                    val part = intent.getIntExtra("part", -1)
                    if (part !in parts.indices) return
                    received[part] = resultCode
                    if (received.size == parts.size) {
                        runCatching { context?.unregisterReceiver(this) }
                        if (continuation.isActive) continuation.resume(received.toSortedMap().values.toList())
                    }
                }
            }
            ContextCompat.registerReceiver(context, receiver, IntentFilter(name), ContextCompat.RECEIVER_NOT_EXPORTED)
            continuation.invokeOnCancellation {
                runCatching { context.unregisterReceiver(receiver) }
                intents.forEach { it.cancel() }
            }
            try {
                intents = parts.indices.map {
                    PendingIntent.getBroadcast(
                        context, it, Intent(name).setPackage(context.packageName).putExtra("part", it),
                        PendingIntent.FLAG_ONE_SHOT or PendingIntent.FLAG_IMMUTABLE
                    )
                }
                if (parts.size == 1) manager.sendTextMessage(to, null, parts.single(), intents.single(), null)
                else manager.sendMultipartTextMessage(to, null, parts, ArrayList(intents), null)
            } catch (error: Exception) {
                runCatching { context.unregisterReceiver(receiver) }
                intents.forEach { it.cancel() }
                if (continuation.isActive) continuation.resumeWith(Result.failure(error))
            }
        }

    private suspend fun whatsApp(context: Context, action: AgentToolAction, to: String, message: String): ToolExecutionResult {
        if (!JarvisCommands.isPhone(to) || message.isBlank()) return action.failed("A phone number and message are required.")
        val number = to.filter(Char::isDigit)
        val sender = CommunicationAccounts.whatsAppSender
        val token = CommunicationAccounts.whatsAppToken
        if (sender.isNotBlank() && token.isNotBlank()) {
            if (!to.startsWith("+")) return action.failed("Use an international phone number beginning with + for WhatsApp Cloud.")
            val body = JSONObject().put("messaging_product", "whatsapp").put("to", number)
                .put("type", "text").put("text", JSONObject().put("body", message))
            return provider(action, "https://graph.facebook.com/v23.0/$sender/messages", token, body, "WhatsApp Cloud") {
                it.optJSONArray("messages")?.optJSONObject(0)?.optString("id").orEmpty()
            }
        }
        val uri = Uri.parse("https://wa.me/$number").buildUpon().appendQueryParameter("text", message).build()
        for (pkg in listOf("com.whatsapp", "com.whatsapp.w4b")) {
            val result = launch(context, Intent(Intent.ACTION_VIEW, uri).setPackage(pkg), action,
                "WhatsApp opened the chat for $number. Review the message and tap Send.")
            if (result.status == ToolExecutionStatus.CONFIRMATION_REQUIRED) return result
        }
        return action.unavailable("Install WhatsApp or configure a WhatsApp Cloud sender in JARVIS settings.")
    }

    private suspend fun email(context: Context, action: AgentToolAction, to: String, message: String): ToolExecutionResult {
        if (!emailPattern.matches(to) || message.isBlank()) return action.failed("A valid email address and message are required.")
        val subject = action.params["subject"].orEmpty()
        val token = CommunicationAccounts.gmailToken
        if (token.isNotBlank()) {
            val encodedSubject = subject.codePoints().toArray().toList().chunked(10).joinToString("\r\n ") { part ->
                val text = part.joinToString("") { String(Character.toChars(it)) }
                val encoded = Base64.encodeToString(text.toByteArray(), Base64.NO_WRAP)
                "=?UTF-8?B?$encoded?="
            }
            val body = Base64.encodeToString(message.toByteArray(), Base64.CRLF)
            val mime = "To: $to\r\nSubject: $encodedSubject\r\n" +
                "MIME-Version: 1.0\r\nContent-Type: text/plain; charset=UTF-8\r\n" +
                "Content-Transfer-Encoding: base64\r\n\r\n$body"
            val raw = Base64.encodeToString(mime.toByteArray(), Base64.URL_SAFE or Base64.NO_WRAP)
            return provider(action, "https://gmail.googleapis.com/gmail/v1/users/me/messages/send", token,
                JSONObject().put("raw", raw), "Gmail API") { it.optString("id") }
        }
        val mail = Uri.parse("mailto:${Uri.encode(to, "@")}?" +
            "subject=${Uri.encode(subject)}&body=${Uri.encode(message)}")
        return launch(context, Intent(Intent.ACTION_SENDTO, mail), action,
            "Android opened the email composer. Review the message and tap Send.")
    }

    private suspend fun provider(
        action: AgentToolAction, url: String, token: String, body: JSONObject, service: String,
        messageId: (JSONObject) -> String
    ): ToolExecutionResult {
        return try {
            val request = Request.Builder().url(url).header("Authorization", "Bearer $token")
                .post(body.toString().toRequestBody(jsonType)).build()
            JarvisHttp.execute(request) { response, _ ->
                if (!response.isSuccessful) {
                    if (response.code in listOf(401, 403)) {
                        action.permission("$service rejected authorization. Check the token and its send permissions.")
                    } else {
                        action.failed("$service returned HTTP ${response.code}. Check the provider before retrying.")
                    }
                } else if (messageId(JSONObject(JarvisHttp.readText(response, 12_000))).isNotBlank()) {
                    action.completed("$service accepted the message and returned a message ID.")
                } else {
                    action.failed("$service did not return a message ID. Check the provider before retrying.")
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            action.failed("Could not verify the $service response. Check the provider before retrying.")
        }
    }
}

internal fun Context.hasPermission(permission: String): Boolean =
    ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED
