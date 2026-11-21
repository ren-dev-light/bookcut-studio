/**
 * Process-Level Android Application Entry Point for BookCut Studio.
 *
 * Architectural Role:
 * - Initializes the global [ResolveApplication] process singleton on app startup.
 * - Exposes a thread-safe `@Volatile` [ResolveApplication.instance] reference for media decoders,
 *   font/asset loaders, and background export engines when operating outside a UI composition scope.
 *
 * BookCut Studio アプリケーションプロセス基底クラス
 *
 * アーキテクチャ上の役割:
 * - アプリ起動時にプロセス全体の [ResolveApplication] シングルトンを初期化します。
 * - UIコンポジション外で動作するメディアデコーダーやバックグラウンド書き出しエンジンから安全に参照可能な
 *   スレッドセーフ（`@Volatile`）なアプリケーションインスタンスを提供します。
 */
package io.github.bookcut.studio

import android.app.Application

/**
 * Root Android [Application] subclass registered in `AndroidManifest.xml`.
 * `AndroidManifest.xml` に登録されるルート [Application] 実装クラス。
 */
class ResolveApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        instance = this
    }

    companion object {
        /**
         * Global process-wide application reference populated during [onCreate].
         * [onCreate] 実行時に設定されるプロセス共有のアプリケーションインスタンス参照。
         */
        @Volatile
        var instance: ResolveApplication? = null
            private set
    }
}
