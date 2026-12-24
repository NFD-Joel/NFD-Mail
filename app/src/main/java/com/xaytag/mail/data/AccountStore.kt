package com.xaytag.mail.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.xaytag.mail.core.Account
import com.xaytag.mail.core.Box
import com.xaytag.mail.core.Category
import com.xaytag.mail.core.Contact
import com.xaytag.mail.core.ListKey
import com.xaytag.mail.core.MailHeader
import com.xaytag.mail.core.Provider
import com.xaytag.mail.core.Security
import com.xaytag.mail.core.Server
import com.xaytag.mail.core.SortMode
import com.xaytag.mail.core.SwipeAction
import com.xaytag.mail.core.ThemeMode
import com.xaytag.mail.core.TopicSettings
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import org.json.JSONArray
import org.json.JSONObject

/** Konten, Einstellungen und Mail-Cache. Passwörter liegen verschlüsselt, der Schlüssel im Android Keystore. */
class AccountStore(context: Context) : AccountData {
    private val prefs = context.getSharedPreferences("accounts", Context.MODE_PRIVATE)
    private val secrets = context.getSharedPreferences("secrets", Context.MODE_PRIVATE)
    private val cacheDir = File(context.filesDir, "headers").apply { mkdirs() }

    fun accounts(): List<Account> {
        val array = JSONArray(prefs.getString("list", "[]"))
        return (0 until array.length()).map { accountFrom(array.getJSONObject(it)) }
    }

    fun save(accounts: List<Account>) {
        val array = JSONArray()
        accounts.forEach { array.put(toJson(it)) }
        prefs.edit().putString("list", array.toString()).commit()
    }

    fun delete(id: String) {
        save(accounts().filterNot { it.id == id })
        secrets.edit().remove(id).commit()
        val names = prefs.edit()
        Box.entries.forEach { names.remove("folder:$id/${it.name}") }
        names.remove("hiddenUnread:$id")
        names.remove("signature:$id")
        names.commit()
        Category.entries.forEach { cacheFile(ListKey(id, it)).delete() }
    }

    /** Name des Ordners auf dem Server. Gespeichert, damit die App ihn nicht bei jedem Start suchen muss. */
    override fun folderName(id: String, box: Box): String? = prefs.getString("folder:$id/${box.name}", null)

    override fun setFolderName(id: String, box: Box, name: String?) {
        prefs.edit().putString("folder:$id/${box.name}", name).apply()
    }

    fun sortMode(view: String): SortMode =
        SortMode.entries.firstOrNull { it.name == prefs.getString("sort:$view", null) } ?: SortMode.DATE

    fun setSortMode(view: String, mode: SortMode) = prefs.edit().putString("sort:$view", mode.name).apply()

    /** Ungelesene Mails auf dem Server, die nicht in der gespeicherten Liste stehen. */
    fun hiddenUnread(id: String): Int = prefs.getInt("hiddenUnread:$id", 0)

    fun setHiddenUnread(id: String, count: Int) = prefs.edit().putInt("hiddenUnread:$id", maxOf(0, count)).apply()

    var theme: ThemeMode
        get() = ThemeMode.entries.firstOrNull { it.name == prefs.getString("theme", null) } ?: ThemeMode.SYSTEM
        set(value) = prefs.edit().putString("theme", value.name).apply()

    var black: Boolean
        get() = prefs.getBoolean("black", false)
        set(value) = prefs.edit().putBoolean("black", value).apply()

    /** Farbige Quadrate bei Absendern. */
    var accents: Boolean
        get() = prefs.getBoolean("accents", true)
        set(value) = prefs.edit().putBoolean("accents", value).apply()

    var compact: Boolean
        get() = prefs.getBoolean("compact", false)
        set(value) = prefs.edit().putBoolean("compact", value).apply()

    var topics: TopicSettings
        get() = runCatching {
            val o = JSONObject(prefs.getString("topics", null) ?: return TopicSettings())
            fun list(name: String) = o.getJSONArray(name).let { a -> (0 until a.length()).map { a.getString(it) } }
            val rules = o.getJSONObject("rules")
            TopicSettings(
                o.getBoolean("on"), list("hidden").toSet(), list("custom"), rules.keys().asSequence().associateWith { rules.getString(it) },
            )
        }.getOrDefault(TopicSettings())
        set(value) {
            val o = JSONObject().put("on", value.on).put("hidden", JSONArray(value.hidden.toList()))
                .put("custom", JSONArray(value.custom)).put("rules", JSONObject(value.rules))
            prefs.edit().putString("topics", o.toString()).apply()
        }

    fun signature(id: String): String = prefs.getString("signature:$id", null).orEmpty()

    fun setSignature(id: String, text: String) = prefs.edit().putString("signature:$id", text).apply()

    /** Sekunden, in denen man das Senden noch zurückholen kann. */
    var undoSeconds: Int
        get() = prefs.getInt("undoSeconds", 10)
        set(value) = prefs.edit().putInt("undoSeconds", value).apply()

    /** Bisherige Empfänger, für Vorschläge beim Schreiben. Bleibt auf dem Handy. */
    fun recipients(): List<Contact> = runCatching {
        val array = JSONArray(prefs.getString("recipients", "[]"))
        (0 until array.length()).map { array.getJSONObject(it) }
            .map { Contact(it.getString("name"), it.getString("address"), it.getInt("score")) }
    }.getOrDefault(emptyList())

    @Synchronized
    fun rememberRecipients(new: List<Contact>) {
        val known = recipients().associateBy { it.address.lowercase() }.toMutableMap()
        // Neu dazugekommene ans Ende, damit beim Kürzen die ältesten herausfallen.
        new.forEach { contact ->
            val old = known.remove(contact.address.lowercase())
            known[contact.address.lowercase()] =
                Contact(contact.name.ifBlank { old?.name.orEmpty() }, contact.address, (old?.score ?: 0) + contact.score)
        }
        val array = JSONArray()
        known.values.toList().takeLast(500).forEach {
            array.put(JSONObject().put("name", it.name).put("address", it.address).put("score", it.score))
        }
        prefs.edit().putString("recipients", array.toString()).apply()
    }

    var lock: Boolean
        get() = prefs.getBoolean("lock", false)
        set(value) = prefs.edit().putBoolean("lock", value).apply()

    /** Ob das Widget Absender und Betreff zeigt oder nur die Zahl. */
    var widgetDetails: Boolean
        get() = prefs.getBoolean("widgetDetails", true)
        set(value) = prefs.edit().putBoolean("widgetDetails", value).apply()

    var conversations: Boolean
        get() = prefs.getBoolean("conversations", true)
        set(value) = prefs.edit().putBoolean("conversations", value).apply()

    var askedNotifications: Boolean
        get() = prefs.getBoolean("askedNotifications", false)
        set(value) = prefs.edit().putBoolean("askedNotifications", value).apply()

    /** Anhänge schon beim Lesen einer Mail laden, damit sie sich sofort öffnen. */
    var preloadFiles: Boolean
        get() = prefs.getBoolean("preloadFiles", true)
        set(value) = prefs.edit().putBoolean("preloadFiles", value).apply()

    fun swipeRight() = swipe("swipeRight", SwipeAction.TOGGLE_READ)
    fun swipeLeft() = swipe("swipeLeft", SwipeAction.TRASH)

    fun setSwipes(right: SwipeAction, left: SwipeAction) =
        prefs.edit().putString("swipeRight", right.name).putString("swipeLeft", left.name).apply()

    private fun swipe(key: String, default: SwipeAction): SwipeAction =
        SwipeAction.entries.firstOrNull { it.name == prefs.getString(key, null) } ?: default

    override fun secret(id: String): String {
        val raw = Base64.decode(secrets.getString(id, null) ?: error("No password saved"), Base64.NO_WRAP)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, raw, 0, IV_SIZE))
        return String(cipher.doFinal(raw, IV_SIZE, raw.size - IV_SIZE), Charsets.UTF_8)
    }

    override fun setSecret(id: String, value: String) {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val out = cipher.iv + cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        secrets.edit().putString(id, Base64.encodeToString(out, Base64.NO_WRAP)).commit()
    }

    @Synchronized
    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    private fun cacheFile(key: ListKey) = File(
        cacheDir,
        if (key.category == Category.INBOX) "${key.accountId}.json" else "${key.accountId}-${key.category.name}.json",
    )

    @Synchronized
    fun cachedHeaders(key: ListKey): List<MailHeader>? = runCatching {
        val array = JSONArray(cacheFile(key).readText())
        (0 until array.length()).map { i ->
            val o = array.getJSONObject(i)
            MailHeader(
                key.accountId, o.getLong("v"), o.getLong("u"), o.getString("n"), o.getString("f"),
                o.getString("s"), o.getLong("d"), o.getBoolean("r"),
                key.category.box, o.optString("t"), o.optString("ta"),
                if (o.has("m")) o.getString("m") else null,
                o.optString("re").split(' ').filter { it.isNotEmpty() },
                if (o.has("l")) o.getString("l") else null,
            )
        }
    }.getOrNull()

    @Synchronized
    fun cacheHeaders(key: ListKey, mails: List<MailHeader>) {
        val array = JSONArray()
        mails.forEach {
            array.put(
                JSONObject().put("v", it.uidValidity).put("u", it.uid).put("n", it.fromName).put("f", it.fromAddress)
                    .put("s", it.subject).put("d", it.dateMillis).put("r", it.read)
                    .put("t", it.toName).put("ta", it.toAddress).putOpt("m", it.messageId).putOpt("l", it.listInfo)
                    .put("re", it.references.joinToString(" ")),
            )
        }
        cacheFile(key).writeText(array.toString())
    }

    private fun toJson(a: Account) = JSONObject()
        .put("id", a.id).put("provider", a.provider.name).put("name", a.name).put("email", a.email)
        .put("imapUser", a.imapUser).put("smtpUser", a.smtpUser).put("clientId", a.clientId)
        .put("imap", toJson(a.imap)).put("smtp", toJson(a.smtp))

    private fun toJson(s: Server) = JSONObject().put("host", s.host).put("port", s.port).put("security", s.security.name)

    private fun accountFrom(o: JSONObject) = Account(
        id = o.getString("id"),
        provider = Provider.valueOf(o.getString("provider")),
        name = o.getString("name"),
        email = o.getString("email"),
        imapUser = o.getString("imapUser"),
        smtpUser = o.getString("smtpUser"),
        imap = serverFrom(o.getJSONObject("imap")),
        smtp = serverFrom(o.getJSONObject("smtp")),
        clientId = o.optString("clientId"),
    )

    private fun serverFrom(o: JSONObject) =
        Server(o.getString("host"), o.getInt("port"), Security.valueOf(o.getString("security")))

    private companion object {
        const val KEY_ALIAS = "mail-secrets"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_SIZE = 12
    }
}
