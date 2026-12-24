package me.vripper.services

import me.vripper.entities.ArtifactType
import me.vripper.entities.MetadataEntity
import me.vripper.entities.PostActionEntity
import me.vripper.entities.PostEntity
import me.vripper.model.AutomationSettings
import me.vripper.model.TriggerAction
import me.vripper.model.WebhookMethod
import java.io.File
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.time.Duration
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.io.path.exists
import kotlin.io.path.isDirectory
import kotlin.io.path.pathString

/** Resolves automation placeholders and validates requirement templates. */
internal class PostActionPlaceholderResolver(
    private val settingsService: SettingsService,
) {
    fun missingFields(settings: AutomationSettings, metadata: MetadataEntity?): List<String> {
        val values = metadata?.data?.customFields.orEmpty().associate { it.name to it.value }
        val required = LinkedHashSet(settings.requiredCustomFields.filter { it.isNotBlank() })
        buildList {
            if (settings.action == TriggerAction.MOVE) add(settings.moveDestination)
            if (settings.action == TriggerAction.WEBHOOK) {
                add(settings.webhookUrl)
                add(settings.webhookPayload)
            }
            if (settings.action == TriggerAction.SCRIPT) {
                add(settings.scriptPath)
                add(settings.scriptArguments)
            }
        }
            .forEach { template ->
                placeholderNames(template).filter { it.startsWith("cf:") }
                    .map { it.removePrefix("cf:") }
                    .forEach { required.add(it) }
            }
        return required.filter { values[it].isNullOrBlank() }
    }

    fun resolveMoveDestination(
        settings: AutomationSettings,
        post: PostEntity,
        metadata: MetadataEntity?,
    ): Path {
        val resolved = resolve(settings.moveDestination, post, metadata)
        if (resolved.isBlank()) {
            throw IllegalArgumentException("Move destination is empty")
        }
        val path = Path.of(resolved)
        return if (path.isAbsolute) path else Path.of(settingsService.settings.downloadSettings.downloadPath).resolve(path)
    }

    fun resolve(
        template: String,
        post: PostEntity,
        metadata: MetadataEntity?,
        artifact: Path? = null,
    ): String {
        if (template.isBlank()) return template
        val fields = metadata?.data?.customFields.orEmpty().associate { it.name to it.value }
        val folder = Path.of(post.downloadDirectory, post.folderName)
        val artifactPath = artifact
            ?: if (settingsService.settings.automationSettings.compress) {
                folder.resolveSibling("${post.folderName}.zip")
            } else {
                folder
            }
        val progress = if (post.total == 0) 0 else (post.done * 100.0 / post.total).toInt()
        return PLACEHOLDER.replace(template) { match ->
            val key = match.groupValues[1]
            when {
                key == "post.id" -> post.id.toString()
                key == "post.vgPostId" -> post.vgPostId.toString()
                key == "post.title" -> post.postTitle
                key == "post.url" -> post.url
                key == "post.folder" -> post.folderName
                key == "post.directory" -> post.downloadDirectory
                key == "post.path" -> artifactPath.pathString
                key == "post.forum" -> post.forum
                key == "post.thread" -> post.threadTitle
                key == "post.threadId" -> post.vgThreadId.toString()
                key == "post.hosts" -> post.hosts.joinToString(", ")
                key == "post.host" -> post.hosts.firstOrNull().orEmpty()
                key == "post.total" -> post.total.toString()
                key == "post.done" -> post.done.toString()
                key == "post.progress" -> progress.toString()
                key == "post.addedOn" -> post.addedOn.toString()
                key.startsWith("cf:") -> fields[key.removePrefix("cf:")].orEmpty()
                else -> match.value
            }
        }
    }

    private fun placeholderNames(template: String): List<String> {
        if (template.isBlank()) return emptyList()
        return PLACEHOLDER.findAll(template).map { it.groupValues[1] }.toList()
    }

    private companion object {
        val PLACEHOLDER = Regex("\\$\\{([^}]+)}")
    }
}

/** Archive/artifact filesystem operations for post processing and triggers. */
internal class PostActionArchiveAdapter {
    fun artifactTypeOf(path: Path): ArtifactType =
        if (Files.isDirectory(path)) ArtifactType.FOLDER else ArtifactType.ZIP

    fun artifactExists(action: PostActionEntity): Boolean {
        if (action.artifactType != ArtifactType.ZIP) return false
        val path = action.artifactPath.takeIf { it.isNotBlank() } ?: return false
        return runCatching { Files.isRegularFile(Path.of(path)) }.getOrDefault(false)
    }

    fun compress(folder: Path): Path {
        if (!folder.exists() || !folder.isDirectory()) {
            throw IllegalStateException("Post folder does not exist: $folder")
        }
        val zip = folder.resolveSibling("${folder.fileName}.zip")
        val temp = folder.resolveSibling("${folder.fileName}.zip.tmp")
        Files.deleteIfExists(temp)
        try {
            ZipOutputStream(Files.newOutputStream(temp)).use { output ->
                Files.walk(folder).use { paths ->
                    paths.filter { Files.isRegularFile(it) }.forEach { file ->
                        val entryName = folder.relativize(file).toString().replace(File.separatorChar, '/')
                        output.putNextEntry(ZipEntry(entryName))
                        Files.copy(file, output)
                        output.closeEntry()
                    }
                }
            }
            runCatching {
                Files.move(
                    temp,
                    zip,
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE,
                )
            }.getOrElse {
                Files.move(temp, zip, StandardCopyOption.REPLACE_EXISTING)
            }
        } catch (e: Exception) {
            runCatching { Files.deleteIfExists(temp) }
            throw e
        }
        return zip
    }
}

/** Move/copy filesystem adapter used by the trigger pipeline. */
internal class PostActionFileSystemAdapter {
    fun move(source: Path, destinationDirectory: Path, override: Boolean): Path {
        if (!source.exists()) {
            throw IllegalStateException("Source path does not exist: $source")
        }
        val fileName = source.fileName ?: throw IllegalStateException("Invalid source path: $source")
        val target = destinationDirectory.resolve(fileName)
        if (source.toAbsolutePath().normalize() == target.toAbsolutePath().normalize()) {
            return source
        }
        Files.createDirectories(destinationDirectory)
        if (target.exists()) {
            if (!override) {
                throw IllegalStateException("Destination already exists: $target")
            }
            deleteRecursively(target)
        }
        return runCatching<Path> {
            Files.move(source, target, StandardCopyOption.ATOMIC_MOVE)
        }.getOrElse {
            runCatching<Path> { Files.move(source, target) }.getOrElse {
                copyThenDelete(source, target)
                target
            }
        }
    }

    private fun copyThenDelete(source: Path, target: Path) {
        if (Files.isDirectory(source)) {
            Files.walk(source).use { paths ->
                paths.forEach { path ->
                    val relative = source.relativize(path)
                    val destination = target.resolve(relative)
                    if (Files.isDirectory(path)) {
                        Files.createDirectories(destination)
                    } else {
                        destination.parent?.let { Files.createDirectories(it) }
                        Files.copy(path, destination, StandardCopyOption.REPLACE_EXISTING)
                    }
                }
            }
        } else {
            Files.copy(source, target, StandardCopyOption.REPLACE_EXISTING)
        }
        deleteRecursively(source)
    }

    private fun deleteRecursively(path: Path) {
        if (!path.exists()) return
        Files.walk(path).sorted(Comparator.reverseOrder()).forEach(Files::delete)
    }
}

/** Outbound HTTP adapter for webhook triggers. */
internal class PostActionWebhookAdapter(
    private val placeholderResolver: PostActionPlaceholderResolver,
) {
    private val httpClient = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(30))
        .followRedirects(HttpClient.Redirect.NORMAL)
        .build()

    fun call(
        settings: AutomationSettings,
        post: PostEntity,
        metadata: MetadataEntity?,
        artifact: Path?,
    ) {
        if (settings.webhookUrl.isBlank()) {
            throw IllegalArgumentException("Webhook URL is empty")
        }
        val url = placeholderResolver.resolve(settings.webhookUrl, post, metadata, artifact)
        val payload = placeholderResolver.resolve(settings.webhookPayload, post, metadata, artifact)
        val builder = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(30))
        val request = if (settings.webhookMethod == WebhookMethod.GET) {
            builder.GET().build()
        } else {
            builder.header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(payload))
                .build()
        }
        val response = httpClient.send(request, HttpResponse.BodyHandlers.ofString())
        if (response.statusCode() !in 200..299) {
            throw IllegalStateException("Webhook returned HTTP ${response.statusCode()}")
        }
    }
}

/** External process adapter for script triggers. */
internal class PostActionScriptAdapter(
    private val placeholderResolver: PostActionPlaceholderResolver,
) {
    fun run(
        settings: AutomationSettings,
        post: PostEntity,
        folder: Path,
        metadata: MetadataEntity?,
        artifact: Path?,
    ) {
        if (settings.scriptPath.isBlank()) {
            throw IllegalArgumentException("Script path is empty")
        }
        val command = mutableListOf(placeholderResolver.resolve(settings.scriptPath, post, metadata, artifact))
        command.addAll(
            splitArguments(placeholderResolver.resolve(settings.scriptArguments, post, metadata, artifact))
        )
        val process = ProcessBuilder(command)
            .directory(folder.toFile())
            .redirectErrorStream(true)
            .start()
        val output = process.inputStream.bufferedReader().readText()
        val exitCode = process.waitFor()
        if (exitCode != 0) {
            throw IllegalStateException("Script exited with code $exitCode: ${output.take(1_000)}")
        }
    }

    private fun splitArguments(arguments: String): List<String> {
        if (arguments.isBlank()) return emptyList()
        val result = mutableListOf<String>()
        val current = StringBuilder()
        var quoted = false
        arguments.forEach { char ->
            when {
                char == '"' -> quoted = !quoted
                char.isWhitespace() && !quoted -> {
                    if (current.isNotEmpty()) {
                        result.add(current.toString())
                        current.clear()
                    }
                }

                else -> current.append(char)
            }
        }
        if (current.isNotEmpty()) result.add(current.toString())
        return result
    }
}
