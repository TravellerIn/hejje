package com.canis.hejje.data

/** Stands in for the Android app's, which the shared pretend GitHub names files with. */
internal object GithubBackup { fun blobSha(b: ByteArray): String = com.canis.hejje.sync.Pack.git(b) }

internal interface TokenVault { fun seal(plain: String): String; fun open(sealed: String): String? }
