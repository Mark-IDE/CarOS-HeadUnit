package com.caros.headunit

import android.app.Application
import com.caros.headunit.log.JankWatchdog
import com.caros.headunit.log.RunLog

/**
 * 进程入口。放在这里只为两件事：**尽早点装崩溃捕获**、装主线程看门狗。
 *
 * 以前这两件事挂在 `MainActivity.onCreate` 里，问题是从进程起来到 Activity
 * 创建之间还有一段（Application 初始化、ContentProvider、首帧），
 * 那一段崩了完全没有记录——而那恰恰是冷启动最容易出问题的地方。
 */
class CarOsApplication : Application() {

    override fun onCreate() {
        // 崩溃处理器必须先于 super.onCreate() 装好：父类里会初始化一堆系统组件，
        // 真出问题时也希望能留下日志。
        runCatching { RunLog.init(this) }
        super.onCreate()
        JankWatchdog.start()
        RunLog.i("APP", "进程创建")
    }
}
