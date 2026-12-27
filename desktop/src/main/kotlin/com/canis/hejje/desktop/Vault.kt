package com.canis.hejje.desktop

import java.io.IOException
import java.util.concurrent.TimeUnit

/** Something to tell the person, in words for them. */
class Told(message: String) : IOException(message)

/** Where the GitHub token is kept. */
interface Vault {
    fun get(): String?
    fun set(token: String?)
}

/** The desktop's Secret Service (GNOME Keyring, KWallet) through `secret-tool`. The token is never an argument, in a file or in a log. */
object SecretService : Vault {
    private val KEY = arrayOf("service", "hejje-desktop", "account", "github-backup")

    private fun call(vararg args: String, input: String? = null): Pair<Int, String> {
        val p = try { ProcessBuilder("secret-tool", *args).start() } catch (e: IOException) { throw Told("secret-tool is missing: install the package libsecret.") }
        p.outputStream.use { if (input != null) it.write(input.toByteArray()) }
        val out = p.inputStream.readBytes().decodeToString()
        if (!p.waitFor(60, TimeUnit.SECONDS)) { p.destroy(); throw Told("The keyring did not answer.") }
        return p.exitValue() to out
    }

    override fun get(): String? = call("lookup", *KEY).let { (code, out) -> out.trim().takeIf { code == 0 && it.isNotEmpty() } }

    override fun set(token: String?) {
        if (token == null) { call("clear", *KEY); return }
        if (call("store", "--label=Hejje GitHub backup", *KEY, input = token).first != 0) throw Told("The keyring did not take the token. Is it unlocked?")
    }
}
