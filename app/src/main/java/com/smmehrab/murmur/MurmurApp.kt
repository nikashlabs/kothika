package com.smmehrab.murmur

import android.app.Application
import com.smmehrab.murmur.data.MurmurDatabase

class MurmurApp : Application() {
    val database: MurmurDatabase by lazy { MurmurDatabase.create(this) }
}
