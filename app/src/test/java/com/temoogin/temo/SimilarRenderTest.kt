package com.temoogin.temo

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.app.AppCompatDelegate
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import java.io.File

/**
 * «فيديوهات مشابهة» drawn from the real screen: the real Activity, its real layout and
 * adapter, filled from a list the app itself saved after reading a site's own related
 * endpoint. No device is attached, so this is how the screen is inspected.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "ar-rEG-w411dp-h891dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SimilarRenderTest {

    private val savedState = """{"link": "https://www.dailymotion.com/video/x8j1k2l", "title": "", "actor": "", "sections": [{"label": "من نفس الموقع", "items": [{"id": "x8872o1", "title": "Alimentos para un cabello sano", "channel": "DW (Español)", "duration": 141, "views": 86, "thumb": "https://s1.dmcdn.net/v/Tfp511geh0KvrReEH/x360", "link": "https://www.dailymotion.com/video/x8872o1", "source": "dailymotion", "extra": "قبل 2022-02-24"}, {"id": "x13hhmh", "title": "Agenda: Tres titulares, tres visiones | Agenda", "channel": "DW (Español)", "duration": 2552, "views": 21, "thumb": "https://s2.dmcdn.net/v/3y_fv1gRJltDf3cwO/x360", "link": "https://www.dailymotion.com/video/x13hhmh", "source": "dailymotion", "extra": "قبل 2013-08-22"}, {"id": "x8872ny", "title": "Atención plena para la espalda", "channel": "DW (Español)", "duration": 82, "views": 60, "thumb": "https://s2.dmcdn.net/v/Tfp4-1gTdMjWyQjEM/x360", "link": "https://www.dailymotion.com/video/x8872ny", "source": "dailymotion", "extra": "قبل 2022-02-24"}, {"id": "x17qoks", "title": "Turquía: juicio al Estado | Europa semanal", "channel": "DW (Español)", "duration": 313, "views": 22, "thumb": "https://s1.dmcdn.net/v/4OGdi1gR-2Tpa_M5n/x360", "link": "https://www.dailymotion.com/video/x17qoks", "source": "dailymotion", "extra": "قبل 2013-11-28"}, {"id": "x17sh75", "title": "Micromecenazgo | Euromaxx", "channel": "DW (Español)", "duration": 269, "views": 17, "thumb": "https://s1.dmcdn.net/v/4Ob4H1gRfv19iIU2f/x360", "link": "https://www.dailymotion.com/video/x17sh75", "source": "dailymotion", "extra": "قبل 2013-11-29"}, {"id": "x34gxd9", "title": "Entrevista: trucos para mejorar la memoria | En forma", "channel": "DW (Español)", "duration": 213, "views": 39, "thumb": "https://s2.dmcdn.net/v/BGdpj1eoSMDtfTvlO/x360", "link": "https://www.dailymotion.com/video/x34gxd9", "source": "dailymotion", "extra": "قبل 2015-09-03"}]}, {"label": "من مواقع تانية بنفس الاسم", "items": [{"id": "x2uafjh", "title": "طبخ", "channel": "Bottledstupid", "duration": 22, "views": 50, "thumb": "https://s1.dmcdn.net/v/AFPCj1gsgQUhPvjoI/x360", "link": "https://www.dailymotion.com/video/x2uafjh", "source": "dailymotion", "extra": "قبل 2015-06-17"}, {"id": "x8q62xr", "title": "طبخ", "channel": "علي حاج", "duration": 14, "views": 21, "thumb": "https://s1.dmcdn.net/v/VSyvV1e8na2ooC3VQ/x360", "link": "https://www.dailymotion.com/video/x8q62xr", "source": "dailymotion", "extra": "قبل 2023-12-02"}, {"id": "x64sq2p", "title": "العاب طبخ | العاب طبخ new", "channel": "Fevikopag", "duration": 261, "views": 5, "thumb": "https://s2.dmcdn.net/v/M6iy11gsJJHsh2QOv/x360", "link": "https://www.dailymotion.com/video/x64sq2p", "source": "dailymotion", "extra": "قبل 2017-10-16"}, {"id": "x61n9ju", "title": "لعاب طبخ | العب العاب طبخ الكيك", "channel": "Tunicej", "duration": 251, "views": 31, "thumb": "https://s2.dmcdn.net/v/LoWaQ1e0PAEZJZBVJ/x360", "link": "https://www.dailymotion.com/video/x61n9ju", "source": "dailymotion", "extra": "قبل 2017-09-22"}]}]}"""

    @Test
    fun similarScreen() {
        val app = RuntimeEnvironment.getApplication()
        AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_NO)
        app.getSharedPreferences("temo_similar", Context.MODE_PRIVATE)
            .edit().putString("state", savedState).commit()
        val controller = Robolectric.buildActivity(
            SimilarActivity::class.java,
            Intent(app, SimilarActivity::class.java)
        ).setup()
        val activity = controller.get()
        ShadowLooper.idleMainLooper()
        val d = activity.resources.displayMetrics.density
        val w = (411 * d).toInt()
        val list = activity.findViewById<ViewGroup>(R.id.rvSimilar)
        list.measure(
            View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        list.layout(0, 0, w, list.measuredHeight)
        File("/tmp/render-test").mkdirs()
        val bmp = Bitmap.createBitmap(w, list.measuredHeight, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(0xFF121212.toInt())
        list.draw(c)
        File("/tmp/render-test/similar-list.png").outputStream()
            .use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        println("SIMILAR h=" + bmp.height + " rows=" + list.childCount)
        controller.pause().stop().destroy()
    }
}
