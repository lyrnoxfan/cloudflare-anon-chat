package com.lyrnox.qingliao

import android.app.Application
import com.lyrnox.qingliao.core.AppContainer

/** 2.0 Application：持有 AppContainer 单例并在启动时触发本地迁移。 */
class QingliaoApplication : Application() {
    val container: AppContainer by lazy { AppContainer(this) }

    override fun onCreate() {
        super.onCreate()
        container.start()
    }
}
