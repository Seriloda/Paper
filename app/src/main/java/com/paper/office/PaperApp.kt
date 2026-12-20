package com.paper.office

import android.app.Application
import com.paper.core.engine.pdf.PdfEngine
import com.paper.core.storage.MaintenanceWorker
import com.paper.core.storage.PaperServices
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class PaperApp : Application() {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        super.onCreate()
        // The interface language first: text is looked up as screens and engines are first used.
        com.paper.core.common.I18n.init(this)
        // Android has no StAX implementation; POI's OOXML parsing uses Aalto (bundled).
        System.setProperty("javax.xml.stream.XMLInputFactory", "com.fasterxml.aalto.stax.InputFactoryImpl")
        System.setProperty("javax.xml.stream.XMLOutputFactory", "com.fasterxml.aalto.stax.OutputFactoryImpl")
        System.setProperty("javax.xml.stream.XMLEventFactory", "com.fasterxml.aalto.stax.EventFactoryImpl")
        // POI: no log4j backend on device; keep it quiet.
        System.setProperty("log4j2.loggerContextFactory", "org.apache.logging.log4j.simple.SimpleLoggerContextFactory")
        System.setProperty("org.apache.logging.log4j.level", "OFF")

        val services = PaperServices.init(this)
        runCatching { PdfEngine.init(this) }
        appScope.launch {
            // Leftover temp files from a previous crash are never user data: safe to clear.
            runCatching { services.tempDir.listFiles()?.forEach { it.deleteRecursively() } }
        }
        runCatching { MaintenanceWorker.schedule(this) }
    }
}
