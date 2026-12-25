package com.netbox.app.common

import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import okio.buffer

/**
 * Cross-platform file abstraction backed by Okio FileSystem.SYSTEM.
 * API intentionally mirrors the small subset of java.io.File used by NetBox,
 * so shared business logic compiles unchanged on JVM and Kotlin/Native (iOS).
 */
class AppFile private constructor(val path: Path) {

    constructor(path: String) : this(path.toPath(normalize = true))

    constructor(parent: AppFile?, child: String) : this(
        buildString {
            if (parent != null) {
                append(parent.path.toString().trimEnd('/'))
                append('/')
            }
            append(child.trimStart('/'))
        },
    )

    val name: String get() = path.name
    val absolutePath: String get() = path.toString()
    val parentFile: AppFile? get() = path.parent?.let(::AppFile)

    fun exists(): Boolean = runCatching { FileSystem.SYSTEM.exists(path) }.getOrDefault(false)
    fun isDirectory(): Boolean = runCatching { FileSystem.SYSTEM.metadata(path).isDirectory }.getOrDefault(false)
    fun isFile(): Boolean = runCatching { FileSystem.SYSTEM.metadata(path).isRegularFile }.getOrDefault(false)
    fun canExecute(): Boolean = isFile()
    fun length(): Long = size()

    fun size(): Long = runCatching {
        if (FileSystem.SYSTEM.exists(path)) FileSystem.SYSTEM.metadata(path).size ?: 0L else 0L
    }.getOrDefault(0L)

    fun mkdirs(): Boolean = runCatching {
        FileSystem.SYSTEM.createDirectories(path)
        true
    }.getOrDefault(false)

    fun delete(): Boolean = runCatching {
        if (FileSystem.SYSTEM.exists(path)) {
            FileSystem.SYSTEM.delete(path)
            true
        } else false
    }.getOrDefault(false)

    fun deleteRecursively(): Boolean = runCatching {
        if (FileSystem.SYSTEM.exists(path)) {
            FileSystem.SYSTEM.deleteRecursively(path)
            true
        } else false
    }.getOrDefault(false)

    fun listFiles(): List<AppFile> = runCatching {
        if (!exists() || !isDirectory()) emptyList()
        else FileSystem.SYSTEM.list(path).map(::AppFile)
    }.getOrDefault(emptyList())

    fun readBytes(): ByteArray = FileSystem.SYSTEM.read(path) { readByteArray() }

    fun writeBytes(bytes: ByteArray) {
        parentFile?.mkdirs()
        FileSystem.SYSTEM.write(path) { write(bytes) }
    }

    fun readText(): String = readBytes().decodeToString()

    fun writeText(text: String) = writeBytes(text.encodeToByteArray())

    fun appendText(text: String) {
        parentFile?.mkdirs()
        val sink = FileSystem.SYSTEM.appendingSink(path).buffer()
        try {
            sink.writeUtf8(text)
        } finally {
            sink.close()
        }
    }

    fun appendBytes(bytes: ByteArray) {
        parentFile?.mkdirs()
        val sink = FileSystem.SYSTEM.appendingSink(path).buffer()
        try {
            sink.write(bytes)
        } finally {
            sink.close()
        }
    }

    fun copyTo(target: AppFile, overwrite: Boolean = true) {
        if (!overwrite && target.exists()) return
        target.writeBytes(readBytes())
    }

    fun renameTo(target: AppFile): Boolean = runCatching {
        target.parentFile?.mkdirs()
        runCatching { FileSystem.SYSTEM.atomicMove(path, target.path) }.onFailure {
            copyTo(target, overwrite = true)
            delete()
        }
        true
    }.getOrDefault(false)

    fun sink() = run {
        parentFile?.mkdirs()
        FileSystem.SYSTEM.sink(path).buffer()
    }

    fun source() = FileSystem.SYSTEM.source(path).buffer()

    override fun equals(other: Any?): Boolean = other is AppFile && path == other.path
    override fun hashCode(): Int = path.hashCode()
    override fun toString(): String = absolutePath
}

fun AppFile.resolve(child: String): AppFile = AppFile(this, child)
