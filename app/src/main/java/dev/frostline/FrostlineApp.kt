package dev.frostline

import android.app.Application
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import dev.frostline.data.FaaData
import dev.frostline.data.Prefs

class FrostlineApp : Application() {
    lateinit var faa: FaaData private set
    lateinit var prefs: Prefs private set

    override fun onCreate() {
        super.onCreate()
        PDFBoxResourceLoader.init(this)
        faa = FaaData(this)
        prefs = Prefs(this)
    }
}
