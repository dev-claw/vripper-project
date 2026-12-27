package me.vripper.host

import me.vripper.model.Settings
import me.vripper.services.download.ImageDownloadReporter
import me.vripper.services.download.ImageDownloadRunnable
import me.vripper.entities.ImageEntity
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.koin.core.component.KoinComponent
import org.koin.core.qualifier.named
import org.koin.dsl.koinApplication
import org.koin.dsl.module

class HostRegistryTest {

    @Test
    fun `finds the first host supporting a url`() {
        val fake = FakeHost()
        val imgbox = ImgboxHost()
        val registry = HostRegistry(listOf(fake, imgbox))

        assertEquals(listOf(fake, imgbox), registry.all())
        assertSame(fake, registry.findSupported("fake://image?kb=1"))
        assertSame(imgbox, registry.findSupported("https://imgbox.com/abc"))
        assertNull(registry.findSupported("https://unsupported.example/image"))
        assertSame(imgbox, registry.requireSupported("https://imgbox.com/abc"))
    }

    @Test
    fun `rejects urls without a supporting host`() {
        val registry = HostRegistry(listOf(ImgboxHost()))

        val error = assertThrows(NoSuchElementException::class.java) {
            registry.requireSupported("https://unsupported.example/image")
        }
        assertTrue(error.message!!.contains("https://unsupported.example/image"))
    }

    @Test
    fun `host equality and description use supported addresses`() {
        val first = ImgboxHost()
        val second = ImgboxHost()
        val different = PixhostHost()

        assertEquals(first, second)
        assertEquals(first.hashCode(), second.hashCode())
        assertEquals(listOf("imgbox.com").toString(), first.toString())
        assertTrue(first != different)
        assertTrue(first.isSupported("https://www.imgbox.com/abc"))
    }

    @Test
    fun `derives default image names from urls`() {
        assertEquals("image", ImgboxHost().getDefaultImageName("https://cdn.example/path/image.jpg"))
        assertEquals("no-extension", ImgboxHost().getDefaultImageName("https://cdn.example/no-extension"))
    }

    @Test
    fun `fromKoin returns registered registry or builds one from host definitions`() {
        val fake = FakeHost()
        val registered = HostRegistry(listOf(ImgboxHost()))
        val koinApp = koinApplication {
            modules(module {
                single { fake }
                single { registered }
            })
        }
        try {
            val component = object : KoinComponent {
                override fun getKoin() = koinApp.koin
            }
            assertSame(registered, HostRegistry.fromKoin(component))
        } finally {
            koinApp.close()
        }

        val fallbackApp = koinApplication {
            modules(module {
                single<Host>(named("fake")) { fake }
                single<Host>(named("imgbox")) { ImgboxHost() }
            })
        }
        try {
            val component = object : KoinComponent {
                override fun getKoin() = fallbackApp.koin
            }
            val registry = HostRegistry.fromKoin(component)
            assertEquals(setOf(fake, ImgboxHost()), registry.all().toSet())
        } finally {
            fallbackApp.close()
        }
    }

    @Test
    fun `fake host resolves to its own url and name`() {
        val context = ImageDownloadRunnable.Context(
            ImageEntity(url = "fake://image?kb=1", thumbUrl = "", host = 16, index = 0),
            Settings(),
            object : ImageDownloadReporter {
                override fun onSize(image: ImageEntity) = Unit
                override fun onProgress(image: ImageEntity) = Unit
                override fun onFinished(image: ImageEntity) = Unit
            },
        )

        assertEquals("image?kb=1" to "fake://image?kb=1", FakeHost().resolve(context))
    }
}
