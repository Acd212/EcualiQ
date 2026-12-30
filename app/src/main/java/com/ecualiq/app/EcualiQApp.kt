package com.ecualiq.app

import android.app.Application
import com.ecualiq.app.data.EqStorage

class EcualiQApp : Application() {

    override fun onCreate() {
        super.onCreate()
        EqStorage.init(this)
    }
}
