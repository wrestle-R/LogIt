package dev.logit.app

import android.app.Application
import android.app.Instrumentation
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Source
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Opt-in Android emulator test. Never use the installed app's Firebase project or account. */
internal object ArchiveDeviceTest {
    private const val project = "demo-logit"

    fun connect(app: Application) {
        check(app.packageName.endsWith(".qa"))
        FirebaseApp.getApps(app).firstOrNull { it.name == FirebaseApp.DEFAULT_APP_NAME }?.delete()
        FirebaseApp.initializeApp(app, FirebaseOptions.Builder()
            .setProjectId(project).setApplicationId("1:123456789:android:aaaaaaaaaaaaaaaa")
            .setApiKey("demo-logit-local-only").build())
        Store.auth.useEmulator("10.0.2.2", 9099)
        FirebaseFirestore.getInstance().useEmulator("10.0.2.2", 8080)
    }

    private fun <T> Task<T>.awaitResult(): T = Tasks.await(this, 30, TimeUnit.SECONDS)

    fun run(runner: Instrumentation) {
        check(FirebaseApp.getInstance().options.projectId == project)
        val auth = Store.auth
        val demo = Store.demo
        Store.prefs.edit().putBoolean("demo", false).commit()
        try {
            val uid = checkNotNull(auth.signInAnonymously().awaitResult().user).uid
            val db = FirebaseFirestore.getInstance()
            val live = db.collection("habits").document()
            val archived = db.collection(archiveCollection).document(live.id)
            val original = mapOf("name" to "Reading", "userId" to uid, "dailyCounts" to mapOf("2027-01-01" to 4L))
            live.set(original).awaitResult()
            fun archive() {
                val latch = CountDownLatch(1)
                var error: String? = null
                runner.runOnMainSync { Store.delete(uid, live.id) { error = it; latch.countDown() } }
                check(latch.await(30, TimeUnit.SECONDS)) { "Archive callback timed out" }
                check(error == null) { error.orEmpty() }
            }
            archive()
            val first = archived.get(Source.SERVER).awaitResult()
            check(first.get("activity") == original)
            archive()
            changeArchive(uid, first, true).awaitResult()
            check(live.get(Source.SERVER).awaitResult().data == original)
            archive()
            val stale = runCatching { changeArchive(uid, first, false).awaitResult() }
            check(stale.isFailure) { "An outdated confirmation deleted a newer archive" }
            val fresh = archived.get(Source.SERVER).awaitResult()
            check(fresh.get("activity") == original)
            changeArchive(uid, fresh, false).awaitResult()
            for (collection in listOf("habits", archiveCollection)) {
                check(db.collection(collection).whereEqualTo("userId", uid).get(Source.SERVER).awaitResult().isEmpty)
            }
        } finally {
            auth.signOut()
            Store.prefs.edit().putBoolean("demo", demo).commit()
        }
    }
}
