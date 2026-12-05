package org.michimusic.core.models

import java.io.File

/**
 * Autoridad canónica única para resolver identidades, claves de transferencia
 * y rutas de archivos finales y temporales entre todos los componentes
 * (SyncWorker, LinkTransferManager, AirCatTransferClient y Checkpoints).
 */
object TransferFileIdentity {

    private val UNSAFE_CHARS_REGEX = Regex("[^A-Za-z0-9._-]")

    /**
     * Sanitiza un segmento de ruta para evitar path traversal, caracteres prohibidos
     * o colisiones por espacios en blanco. Si la cadena original contiene caracteres
     * sanitizados o potencialmente ambiguos, se adjunta un sufijo determinista basado en SHA-256
     * (16 caracteres hexadecimales) para garantizar resistencia criptográfica contra colisiones.
     */
    fun safeSegment(value: String, default: String = "segment"): String {
        val trimmed = value.trim()
        val sanitized = trimmed.replace(UNSAFE_CHARS_REGEX, "_")
        val base = sanitized.ifBlank { default }
        return if (trimmed != sanitized && trimmed.isNotBlank()) {
            val md = java.security.MessageDigest.getInstance("SHA-256")
            val hashBytes = md.digest(trimmed.toByteArray(Charsets.UTF_8))
            val hashHex = hashBytes.take(8).joinToString("") { "%02x".format(it) }
            "${base}_$hashHex"
        } else {
            base
        }
    }

    /**
     * Construye el nombre canónico del archivo final descargado.
     */
    fun buildFinalFileName(
        remoteDeviceId: String,
        destinationLibraryId: String,
        trackId: String,
        format: String,
        representationId: String = "",
    ): String {
        val ext = safeSegment(format.lowercase().takeIf { it.isNotBlank() } ?: "mp3", default = "mp3")
        val safeTrack = safeSegment(trackId, default = "track")
        val safeRep = if (representationId.isNotBlank()) "_${safeSegment(representationId)}" else ""

        return if (remoteDeviceId.isNotBlank() && destinationLibraryId.isNotBlank()) {
            val safeDev = safeSegment(remoteDeviceId, default = "device")
            val safeLib = safeSegment(destinationLibraryId, default = "lib")
            "${safeDev}_${safeLib}_${safeTrack}${safeRep}.$ext"
        } else {
            "${safeTrack}${safeRep}.$ext"
        }
    }

    /**
     * Construye el nombre canónico del archivo temporal .part.
     * Si planId está presente, aisla físicamente el parcial vinculándolo al plan.
     */
    fun buildTempFileName(
        finalFileName: String,
        planId: String = "",
    ): String {
        return if (planId.isNotBlank()) {
            val safePlan = safeSegment(planId, default = "plan")
            "${finalFileName}_${safePlan}.part"
        } else {
            "${finalFileName}.part"
        }
    }

    /**
     * Construye la clave canónica de transferencia (transferKey).
     */
    fun buildTransferKey(
        remoteDeviceId: String,
        destinationLibraryId: String,
        trackId: String,
        planId: String = "",
        representationId: String = "",
    ): String {
        val repSuffix = if (representationId.isNotBlank()) ":$representationId" else ""
        return if (remoteDeviceId.isNotBlank() && destinationLibraryId.isNotBlank()) {
            if (planId.isNotBlank()) {
                "$remoteDeviceId:$destinationLibraryId:$trackId:$planId$repSuffix"
            } else {
                "$remoteDeviceId:$destinationLibraryId:$trackId$repSuffix"
            }
        } else {
            "$trackId$repSuffix"
        }
    }

    /**
     * Resuelve de forma segura el archivo final y temporal asegurando que permanezcan
     * dentro del directorio gestionado y sin path traversal.
     */
    fun resolveFiles(
        musicDir: File,
        remoteDeviceId: String,
        destinationLibraryId: String,
        trackId: String,
        format: String,
        planId: String = "",
        representationId: String = "",
    ): Pair<File, File> {
        val finalName = buildFinalFileName(remoteDeviceId, destinationLibraryId, trackId, format, representationId)
        val tempName = buildTempFileName(finalName, planId)

        val finalFile = File(musicDir, finalName)
        val tempFile = File(musicDir, tempName)

        // Verificación de seguridad robusta: confinamiento estricto por componentes jerárquicos de ruta
        val basePath = musicDir.toPath().toAbsolutePath().normalize()
        val finalPath = finalFile.toPath().toAbsolutePath().normalize()
        val tempPath = tempFile.toPath().toAbsolutePath().normalize()

        check(finalPath.startsWith(basePath)) {
            "Path traversal detectado en archivo final: ${finalFile.absolutePath}"
        }
        check(tempPath.startsWith(basePath)) {
            "Path traversal detectado en archivo temporal: ${tempFile.absolutePath}"
        }

        // Los ancestros de plataforma sobre musicDir (por ejemplo /data/user/0
        // en Android) pertenecen al sandbox del sistema y no al contenido que
        // gestionamos. La raíz gestionada y todo lo que cuelga de ella sí se
        // validan: un symlink dentro de synced_music sigue siendo un rechazo.
        assertNoSymbolicLinksWithin(finalPath, basePath)
        assertNoSymbolicLinksWithin(tempPath, basePath)
        if (java.nio.file.Files.isSymbolicLink(basePath)) {
            throw SecurityException("Acceso no autorizado: componente de ruta es un enlace simbólico ($basePath)")
        }

        return Pair(finalFile, tempFile)
    }

    /**
     * Comprueba recursivamente que ningún componente del path sea un enlace simbólico.
     */
    fun assertNoSymbolicLinks(path: java.nio.file.Path) {
        assertNoSymbolicLinksWithin(path, stopAt = null)
    }

    /**
     * Valida la jerarquía desde [path] hasta [stopAt] inclusive. Con [stopAt]
     * nulo recorre hasta la raíz del sistema; con una raíz gestionada deja
     * fuera los ancestros de plataforma que el sistema operativo controla.
     */
    private fun assertNoSymbolicLinksWithin(
        path: java.nio.file.Path,
        stopAt: java.nio.file.Path?,
    ) {
        var current: java.nio.file.Path? = path
        while (current != null) {
            if (java.nio.file.Files.isSymbolicLink(current)) {
                throw SecurityException("Acceso no autorizado: componente de ruta es un enlace simbólico ($current)")
            }
            if (stopAt != null && current == stopAt) return
            current = current.parent
        }
        if (stopAt != null) {
            throw SecurityException("Acceso no autorizado: ruta fuera del directorio gestionado ($path)")
        }
    }
}
