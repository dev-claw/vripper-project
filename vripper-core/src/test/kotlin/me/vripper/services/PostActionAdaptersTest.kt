package me.vripper.services

import com.sun.net.httpserver.HttpServer
import me.vripper.entities.ActionState
import me.vripper.entities.ArtifactType
import me.vripper.entities.CustomField
import me.vripper.entities.MetadataEntity
import me.vripper.entities.PostActionEntity
import me.vripper.entities.PostEntity
import me.vripper.model.AutomationSettings
import me.vripper.model.TriggerAction
import me.vripper.model.WebhookMethod
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDateTime
import java.util.concurrent.CopyOnWriteArrayList
import java.util.zip.ZipFile

class PostActionAdaptersTest {

    @TempDir
    lateinit var tempDir: Path

    private val post get() = PostEntity(
        id = 5,
        postTitle = "Title",
        threadTitle = "Thread",
        forum = "Forum",
        url = "https://example.com/post/5",
        token = "token",
        vgPostId = 99,
        vgThreadId = 7,
        total = 4,
        hosts = linkedSetOf("imgbox", "pixhost"),
        downloadDirectory = tempDir.resolve("base").toString(),
        addedOn = LocalDateTime.of(2024, 5, 6, 7, 8, 9),
        folderName = "Folder",
        done = 3,
    )
    private val metadata = MetadataEntity(
        postIdRef = 5,
        data = MetadataEntity.Data(
            resolvedNames = listOf("a.jpg"),
            customFields = listOf(CustomField("approved", "yes"), CustomField("other", "")),
        ),
    )

    @Test
    fun `missing fields combines required custom fields and template placeholders`() {
        val settingsService = SettingsService(me.vripper.event.EventBus)
        val resolver = PostActionPlaceholderResolver(settingsService)
        val settings = AutomationSettings(
            enabled = true,
            action = TriggerAction.MOVE,
            moveDestination = "dest-\${cf:approved}/\${cf:missing}",
            requiredCustomFields = listOf("approved", " ", "manual"),
        )

        assertEquals(listOf("manual", "missing"), resolver.missingFields(settings, metadata))
        assertEquals(listOf("approved", "manual", "missing"), resolver.missingFields(settings, null))
    }

    @Test
    fun `missing fields checks action template placeholders and required fields`() {
        val resolver = PostActionPlaceholderResolver(SettingsService(me.vripper.event.EventBus))

        assertEquals(
            listOf("webhookTarget"),
            resolver.missingFields(
                AutomationSettings(
                    action = TriggerAction.WEBHOOK,
                    webhookUrl = "https://example.com/\${cf:webhookTarget}",
                    webhookPayload = "",
                ),
                metadata,
            ).filter { it != "" },
        )
        assertEquals(
            emptyList<String>(),
            resolver.missingFields(
                AutomationSettings(
                    action = TriggerAction.NONE,
                    requiredCustomFields = listOf("approved"),
                ),
                metadata,
            ),
        )
    }

    @Test
    fun `resolves all post placeholders and preserves unknown ones`() {
        val resolver = PostActionPlaceholderResolver(SettingsService(me.vripper.event.EventBus))
        val template = listOf(
            "\${post.id}",
            "\${post.vgPostId}",
            "\${post.title}",
            "\${post.url}",
            "\${post.folder}",
            "\${post.directory}",
            "\${post.path}",
            "\${post.forum}",
            "\${post.thread}",
            "\${post.threadId}",
            "\${post.hosts}",
            "\${post.host}",
            "\${post.total}",
            "\${post.done}",
            "\${post.progress}",
            "\${post.addedOn}",
            "\${cf:approved}",
            "\${cf:other}",
            "\${cf:unknown}",
            "\${unknown}",
        ).joinToString("|")

        val base = tempDir.resolve("base")
        assertEquals(
            "5|99|Title|https://example.com/post/5|Folder|$base|${base.resolve("Folder")}|Forum|Thread|7|" +
                "imgbox, pixhost|imgbox|4|3|75|2024-05-06T07:08:09|yes|||\${unknown}",
            resolver.resolve(template, post, metadata),
        )
        assertEquals(
            "/custom/artifact.zip",
            resolver.resolve("\${post.path}", post, metadata, Path.of("/custom/artifact.zip")),
        )
        assertEquals("  ", resolver.resolve("  ", post, metadata))
        assertEquals(
            "0",
            resolver.resolve("\${post.progress}", post.copy(total = 0), metadata),
        )
    }

    @Test
    fun `defaults artifact path based on compression setting`() {
        val settingsService = SettingsService(me.vripper.event.EventBus)
        val resolver = PostActionPlaceholderResolver(settingsService)

        assertEquals(
            tempDir.resolve("base").resolve("Folder").toString(),
            resolver.resolve("\${post.path}", post, metadata),
        )
        settingsService.settings = settingsService.settings.copy(
            automationSettings = AutomationSettings(compress = true),
        )
        assertEquals(
            tempDir.resolve("base").resolve("Folder.zip").toString(),
            resolver.resolve("\${post.path}", post, metadata),
        )
    }

    @Test
    fun `resolves move destination relative to download path`() {
        val settingsService = SettingsService(me.vripper.event.EventBus)
        settingsService.settings = settingsService.settings.copy(
            downloadSettings = settingsService.settings.downloadSettings.copy(
                downloadPath = tempDir.toString(),
            ),
        )
        val resolver = PostActionPlaceholderResolver(settingsService)

        assertEquals(
            tempDir.resolve("dest-Title"),
            resolver.resolveMoveDestination(
                AutomationSettings(action = TriggerAction.MOVE, moveDestination = "dest-\${post.title}"),
                post,
                metadata,
            ),
        )
        assertEquals(
            Path.of("/absolute/dest"),
            resolver.resolveMoveDestination(
                AutomationSettings(action = TriggerAction.MOVE, moveDestination = "/absolute/dest"),
                post,
                metadata,
            ),
        )
        assertThrows(IllegalArgumentException::class.java) {
            resolver.resolveMoveDestination(
                AutomationSettings(action = TriggerAction.MOVE, moveDestination = " "),
                post,
                metadata,
            )
        }
    }

    @Test
    fun `archive adapter identifies types and existing artifacts`() {
        val adapter = PostActionArchiveAdapter()
        val folder = Files.createDirectory(tempDir.resolve("folder"))
        val file = Files.writeString(tempDir.resolve("file.zip"), "content")

        assertEquals(ArtifactType.FOLDER, adapter.artifactTypeOf(folder))
        assertEquals(ArtifactType.ZIP, adapter.artifactTypeOf(file))

        assertTrue(adapter.artifactExists(PostActionEntity(postIdRef = 1, artifactType = ArtifactType.ZIP, artifactPath = file.toString())))
        assertFalse(adapter.artifactExists(PostActionEntity(postIdRef = 1, artifactType = ArtifactType.ZIP, artifactPath = folder.toString())))
        assertFalse(adapter.artifactExists(PostActionEntity(postIdRef = 1, artifactType = ArtifactType.FOLDER, artifactPath = file.toString())))
        assertFalse(adapter.artifactExists(PostActionEntity(postIdRef = 1, artifactType = ArtifactType.ZIP, artifactPath = "")))
        assertFalse(adapter.artifactExists(PostActionEntity(postIdRef = 1, artifactType = ArtifactType.ZIP, artifactPath = "bad\u0000path")))
    }

    @Test
    fun `archive adapter compresses folders and replaces existing zip`() {
        val adapter = PostActionArchiveAdapter()
        val folder = Files.createDirectories(tempDir.resolve("post/nested"))
        Files.writeString(tempDir.resolve("post/root.txt"), "root")
        Files.writeString(folder.resolve("child.txt"), "child")

        val zip = adapter.compress(tempDir.resolve("post"))

        assertEquals(tempDir.resolve("post.zip"), zip)
        assertTrue(Files.isRegularFile(zip))
        assertFalse(Files.exists(tempDir.resolve("post.zip.tmp")))
        ZipFile(zip.toFile()).use { archive ->
            assertEquals(
                setOf("root.txt", "nested/child.txt"),
                archive.entries().asSequence().map { it.name }.toSet(),
            )
            assertEquals(
                "child",
                archive.getInputStream(archive.getEntry("nested/child.txt")).bufferedReader().readText(),
            )
        }

        Files.writeString(folder.resolve("new.txt"), "new")
        adapter.compress(tempDir.resolve("post"))
        ZipFile(zip.toFile()).use { archive ->
            assertTrue(archive.entries().asSequence().any { it.name == "nested/new.txt" })
        }
    }

    @Test
    fun `archive adapter rejects missing or non folder paths`() {
        val adapter = PostActionArchiveAdapter()
        val file = Files.writeString(tempDir.resolve("not-folder.txt"), "x")

        assertThrows(IllegalStateException::class.java) {
            adapter.compress(tempDir.resolve("missing"))
        }
        assertThrows(IllegalStateException::class.java) {
            adapter.compress(file)
        }
    }

    @Test
    fun `archive adapter removes temporary zip when replacement fails`() {
        val adapter = PostActionArchiveAdapter()
        val root = Files.createDirectories(tempDir.resolve("collide"))
        val folder = Files.createDirectories(root.resolve("post"))
        Files.writeString(folder.resolve("a.txt"), "a")
        val blockedZip = Files.createDirectories(root.resolve("post.zip"))
        Files.writeString(blockedZip.resolve("keep.txt"), "keep")

        assertThrows(Exception::class.java) {
            adapter.compress(root.resolve("post"))
        }
        assertFalse(Files.exists(root.resolve("post.zip.tmp")))
        assertTrue(Files.exists(blockedZip.resolve("keep.txt")))
    }

    @Test
    fun `filesystem adapter moves files and directories`() {
        val adapter = PostActionFileSystemAdapter()
        val sourceFile = Files.writeString(tempDir.resolve("source.txt"), "data")
        val fileTargetDir = tempDir.resolve("new/nested")

        val movedFile = adapter.move(sourceFile, fileTargetDir, override = false)

        assertEquals(fileTargetDir.resolve("source.txt"), movedFile)
        assertFalse(Files.exists(sourceFile))
        assertEquals("data", Files.readString(movedFile))

        val sourceDir = tempDir.resolve("source-dir")
        Files.createDirectories(sourceDir.resolve("sub"))
        Files.writeString(sourceDir.resolve("a.txt"), "a")
        val movedDir = adapter.move(sourceDir, tempDir.resolve("moved"), override = false)

        assertEquals(tempDir.resolve("moved/source-dir"), movedDir)
        assertEquals("a", Files.readString(movedDir.resolve("a.txt")))
        assertFalse(Files.exists(sourceDir))
    }

    @Test
    fun `filesystem adapter returns source when already in destination`() {
        val adapter = PostActionFileSystemAdapter()
        val source = Files.writeString(tempDir.resolve("same.txt"), "same")

        assertEquals(source, adapter.move(source, tempDir, override = false))
        assertTrue(Files.exists(source))
    }

    @Test
    fun `filesystem adapter respects override and rejects existing destinations`() {
        val adapter = PostActionFileSystemAdapter()
        val source = Files.writeString(tempDir.resolve("source.txt"), "new")
        val destination = Files.createDirectories(tempDir.resolve("dest"))
        val existing = Files.writeString(destination.resolve("source.txt"), "old")

        val error = assertThrows(IllegalStateException::class.java) {
            adapter.move(source, destination, override = false)
        }
        assertTrue(error.message!!.contains(existing.toString()))
        assertTrue(Files.exists(source))
        assertEquals("old", Files.readString(existing))

        val moved = adapter.move(source, destination, override = true)
        assertEquals(existing, moved)
        assertFalse(Files.exists(source))
        assertEquals("new", Files.readString(existing))

        val sourceDir = tempDir.resolve("dir-source")
        Files.createDirectories(sourceDir.resolve("child"))
        Files.writeString(sourceDir.resolve("file.txt"), "dir-new")
        val existingDir = Files.createDirectories(tempDir.resolve("dir-dest/dir-source/child"))
        Files.writeString(existingDir.resolve("old.txt"), "old")
        adapter.move(sourceDir, tempDir.resolve("dir-dest"), override = true)
        assertEquals("dir-new", Files.readString(tempDir.resolve("dir-dest/dir-source/file.txt")))
        assertFalse(Files.exists(tempDir.resolve("dir-dest/dir-source/child/old.txt")))
    }

    @Test
    fun `filesystem adapter validates source path`() {
        val adapter = PostActionFileSystemAdapter()

        assertThrows(IllegalStateException::class.java) {
            adapter.move(tempDir.resolve("missing"), tempDir, override = false)
        }
        val root = File.listRoots().first().toPath()
        assertThrows(IllegalStateException::class.java) {
            adapter.move(root, tempDir, override = false)
        }
    }

    @Test
    fun `script adapter runs commands with resolved arguments`() {
        val resolver = PostActionPlaceholderResolver(SettingsService(me.vripper.event.EventBus))
        val adapter = PostActionScriptAdapter(resolver)
        val java = Path.of(System.getProperty("java.home"), "bin", if (isWindows()) "java.exe" else "java")
        val metadata = MetadataEntity(
            postIdRef = 5,
            data = MetadataEntity.Data(
                resolvedNames = emptyList(),
                customFields = listOf(CustomField("java", java.toString())),
            ),
        )

        adapter.run(
            AutomationSettings(
                action = TriggerAction.SCRIPT,
                scriptPath = "\${cf:java}",
                scriptArguments = "-Dtest=\"\${post.title} world\" -version",
            ),
            post,
            tempDir,
            metadata,
            artifact = null,
        )
    }

    @Test
    fun `script adapter reports failures and rejects blank script path`() {
        val resolver = PostActionPlaceholderResolver(SettingsService(me.vripper.event.EventBus))
        val adapter = PostActionScriptAdapter(resolver)
        val java = Path.of(System.getProperty("java.home"), "bin", if (isWindows()) "java.exe" else "java").toString()

        assertThrows(IllegalArgumentException::class.java) {
            adapter.run(AutomationSettings(action = TriggerAction.SCRIPT, scriptPath = " "), post, tempDir, null, null)
        }

        val error = assertThrows(IllegalStateException::class.java) {
            adapter.run(
                AutomationSettings(
                    action = TriggerAction.SCRIPT,
                    scriptPath = java,
                    scriptArguments = "-invalid-option-for-test",
                ),
                post,
                tempDir,
                null,
                null,
            )
        }
        assertTrue(error.message!!.contains("Script exited with code"))
    }

    @Test
    fun `webhook adapter sends GET and POST requests with resolved placeholders`() {
        val requests = CopyOnWriteArrayList<Triple<String, String, String>>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            val body = exchange.requestBody.bufferedReader().readText()
            requests.add(
                Triple(
                    exchange.requestMethod,
                    exchange.requestURI.toString(),
                    body,
                )
            )
            if (exchange.requestURI.path == "/fail") {
                exchange.sendResponseHeaders(500, -1)
            } else {
                exchange.sendResponseHeaders(204, -1)
            }
            exchange.close()
        }
        server.start()
        try {
            val resolver = PostActionPlaceholderResolver(SettingsService(me.vripper.event.EventBus))
            val adapter = PostActionWebhookAdapter(resolver)
            val base = "http://127.0.0.1:${server.address.port}"

            adapter.call(
                AutomationSettings(
                    action = TriggerAction.WEBHOOK,
                    webhookMethod = WebhookMethod.GET,
                    webhookUrl = "$base/ok?post=\${post.id}",
                    webhookPayload = "ignored",
                ),
                post,
                metadata,
                null,
            )
            adapter.call(
                AutomationSettings(
                    action = TriggerAction.WEBHOOK,
                    webhookMethod = WebhookMethod.POST,
                    webhookUrl = "$base/ok",
                    webhookPayload = "{\"id\":\${post.id},\"title\":\"\${post.title}\"}",
                ),
                post,
                metadata,
                null,
            )

            assertEquals("GET", requests[0].first)
            assertTrue(requests[0].second.contains("/ok?post=5"))
            assertEquals("", requests[0].third)
            assertEquals("POST", requests[1].first)
            assertEquals("/ok", requests[1].second)
            assertEquals("{\"id\":5,\"title\":\"Title\"}", requests[1].third)

            val error = assertThrows(IllegalStateException::class.java) {
                adapter.call(
                    AutomationSettings(action = TriggerAction.WEBHOOK, webhookUrl = "$base/fail"),
                    post,
                    metadata,
                    null,
                )
            }
            assertTrue(error.message!!.contains("HTTP 500"))
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `webhook adapter rejects blank or invalid URLs`() {
        val resolver = PostActionPlaceholderResolver(SettingsService(me.vripper.event.EventBus))
        val adapter = PostActionWebhookAdapter(resolver)

        assertThrows(IllegalArgumentException::class.java) {
            adapter.call(
                AutomationSettings(action = TriggerAction.WEBHOOK, webhookUrl = " "),
                post,
                metadata,
                null,
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            adapter.call(
                AutomationSettings(action = TriggerAction.WEBHOOK, webhookUrl = "http://[bad"),
                post,
                metadata,
                null,
            )
        }
    }

    @Test
    fun `resolver handles posts without hosts and script accepts blank arguments`() {
        val resolver = PostActionPlaceholderResolver(SettingsService(me.vripper.event.EventBus))
        assertEquals(
            "||",
            resolver.resolve("\${post.host}|\${post.hosts}|", post.copy(hosts = emptySet()), metadata),
        )

        val adapter = PostActionScriptAdapter(resolver)
        val java = Path.of(System.getProperty("java.home"), "bin", if (isWindows()) "java.exe" else "java")
        assertThrows(IllegalStateException::class.java) {
            adapter.run(
                AutomationSettings(
                    action = TriggerAction.SCRIPT,
                    scriptPath = java.toString(),
                    scriptArguments = "   ",
                ),
                post,
                tempDir,
                metadata,
                artifact = null,
            )
        }
        adapter.run(
            AutomationSettings(
                action = TriggerAction.SCRIPT,
                scriptPath = java.toString(),
                scriptArguments = "  -Dspace=\"a b\"   -version  ",
            ),
            post,
            tempDir,
            metadata,
            artifact = null,
        )
    }

    @Test
    fun `filesystem adapter copies and deletes files and directories`() {
        val adapter = PostActionFileSystemAdapter()
        val copyThenDelete = PostActionFileSystemAdapter::class.java.getDeclaredMethod(
            "copyThenDelete",
            Path::class.java,
            Path::class.java,
        )
        copyThenDelete.isAccessible = true

        val sourceDir = Files.createDirectories(tempDir.resolve("copy-source/nested"))
        Files.writeString(sourceDir.resolve("a.txt"), "a")
        val targetDir = tempDir.resolve("copy-target")
        copyThenDelete.invoke(adapter, tempDir.resolve("copy-source"), targetDir)
        assertFalse(Files.exists(tempDir.resolve("copy-source")))
        assertEquals("a", Files.readString(targetDir.resolve("nested/a.txt")))

        val sourceFile = Files.writeString(tempDir.resolve("copy-file.txt"), "file")
        val targetFile = tempDir.resolve("copy-out/copy-file.txt")
        Files.createDirectories(targetFile.parent)
        copyThenDelete.invoke(adapter, sourceFile, targetFile)
        assertFalse(Files.exists(sourceFile))
        assertEquals("file", Files.readString(targetFile))
    }

    private fun isWindows(): Boolean = System.getProperty("os.name").contains("Windows", ignoreCase = true)
}
