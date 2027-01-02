package dev.logit.app

import android.app.Activity
import android.widget.LinearLayout
import android.widget.Toast
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Source
import java.text.DateFormat

internal const val archiveCollection = "logitArchivedHabits"

internal fun cloudProblem(error: Throwable): String = when ((error as? FirebaseFirestoreException)?.code) {
    FirebaseFirestoreException.Code.UNAUTHENTICATED -> "Sign in again to continue."
    FirebaseFirestoreException.Code.PERMISSION_DENIED -> "Access denied. Check your account or the server’s archive permissions."
    FirebaseFirestoreException.Code.UNAVAILABLE, FirebaseFirestoreException.Code.DEADLINE_EXCEEDED ->
        "Can’t reach LogIt. Check your connection and retry."
    FirebaseFirestoreException.Code.ABORTED, FirebaseFirestoreException.Code.ALREADY_EXISTS,
    FirebaseFirestoreException.Code.FAILED_PRECONDITION -> "The activity changed. Refresh and try again."
    else -> "Couldn’t confirm the change. Refresh before trying again."
}

// A missing document can return permission-denied under owner-only read rules.
// Only an authoritative owner-scoped query can settle a stale deletion.
internal fun checkArchiveFailure(owner: String, id: String, error: Exception, result: (String?) -> Unit) {
    if ((error as? FirebaseFirestoreException)?.code != FirebaseFirestoreException.Code.PERMISSION_DENIED ||
        Store.trackingOwner() != owner) return result(cloudProblem(error))
    FirebaseFirestore.getInstance().collection("habits")
        .whereEqualTo("userId", owner)
        .get(Source.SERVER).addOnSuccessListener {
            val gone = it.documents.none { row -> row.id == id } && !it.metadata.isFromCache && !it.metadata.hasPendingWrites()
            result(if (gone && Store.trackingOwner() == owner) null else cloudProblem(error))
        }.addOnFailureListener { result(cloudProblem(it)) }
}

internal fun changeArchive(owner: String, row: DocumentSnapshot, restore: Boolean) =
    FirebaseFirestore.getInstance().runTransaction { tx ->
        val latest = tx.get(row.reference)
        check(Store.trackingOwner() == owner && latest.getString("userId") == owner &&
            latest.getTimestamp("deletedAt") == row.getTimestamp("deletedAt"))
        if (restore) tx.set(row.reference.firestore.collection("habits").document(row.id), checkNotNull(latest.get("activity")))
        tx.delete(row.reference)
        true
    }

internal fun Activity.showArchive() {
    val owner = Store.accountOwner() ?: return
    val db = FirebaseFirestore.getInstance()
    val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    val dialog = PrettyDialog.Builder(this).setTitle("Archived activities")
        .setView(list).setNegativeButton("Close", null).show()
    fun active() = dialog.isShowing && !isDestroyed && !isFinishing && Store.trackingOwner() == owner
    fun showStatus(text: String) {
        list.removeAllViews()
        list.addView(label(text, 14f, Theme.muted).apply {
            accessibilityLiveRegion = android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE
        })
    }
    fun retry(problem: String) {
        showStatus(problem)
        list.addView(button("Refresh") { dialog.dismiss(); if (Store.trackingOwner() == owner) showArchive() })
    }
    fun change(row: DocumentSnapshot, restore: Boolean) {
        if (!active()) return
        showStatus(if (restore) "Restoring…" else "Deleting permanently…")
        changeArchive(owner, row, restore).addOnSuccessListener {
            if (active()) {
                dialog.dismiss()
                Toast.makeText(this, if (restore) "Activity restored" else "Permanently deleted", Toast.LENGTH_SHORT).show()
                showArchive()
            }
        }.addOnFailureListener { if (active()) retry(cloudProblem(it)) }
    }
    showStatus("Loading archive…")
    db.collection(archiveCollection).whereEqualTo("userId", owner).get(Source.SERVER)
        .addOnFailureListener { if (active()) retry(cloudProblem(it)) }
        .addOnSuccessListener { result ->
            if (!active()) return@addOnSuccessListener
            showStatus(if (result.isEmpty) "No archived activities." else "Restore your saved history. Set up phone automations again after restoring.")
            for (row in result.documents.sortedByDescending { it.getTimestamp("deletedAt") }) {
                val name = row.getString("activity.name") ?: "Activity"
                list.addView(label(name, 17f).apply { typeface = Theme.semibold })
                row.getDate("deletedAt")?.let { list.addView(label(DateFormat.getDateTimeInstance().format(it), 13f, Theme.muted)) }
                list.addView(button("Restore") { change(row, true) }.apply { contentDescription = "Restore $name" })
                list.addView(quietAction("Delete permanently") {
                    PrettyDialog.Builder(this).setTitle("Permanently delete $name?")
                        .setMessage("This erases the archived activity and its saved log history. You can’t undo this.")
                        .setNegativeButton("Cancel", null)
                        .setPositiveButton("Delete forever") { _, _ -> change(row, false) }.show()
                }.apply { setTextColor(Theme.destructive); contentDescription = "Permanently delete $name" })
            }
        }
}
