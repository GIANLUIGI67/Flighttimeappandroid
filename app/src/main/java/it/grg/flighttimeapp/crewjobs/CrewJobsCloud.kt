package it.grg.flighttimeapp.crewjobs

import android.util.Log
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.SetOptions
import com.google.firebase.firestore.Source
import com.google.firebase.storage.FirebaseStorage
import com.google.firebase.storage.StorageMetadata
import java.io.File

/**
 * Firebase side of Crew Jobs. Every call is skipped when there is no Firebase user, so the section keeps
 * working fully local. Paths (spec §2b, §4, §6):
 * - `crew_jobs/{uid}` profile, written with merge;
 * - `crew_jobs/{uid}/documents/{docId}` archive metadata, file in Storage `crew_job_docs/{uid}/{docId}`;
 * - Storage `crew_job_docs/{uid}/cv_photo` for the CV photo;
 * - `crew_jobs/{uid}/postings/{id}` job matches written by Cloud Functions; the owner writes only
 *   `status` and `statusUpdatedAt`.
 */
object CrewJobsCloud {
    private const val TAG = "CrewJobsCloud"

    /** [exists] is false when `crew_jobs/{uid}` has no document yet (the other fields are then defaults). */
    data class RemoteProfile(
        val cv: CrewCv,
        val activelyLooking: Boolean,
        val categories: Set<CrewJobCategory>,
        val exists: Boolean = true,
        /** `cvEditedAt`: when the user last changed this CV, epoch ms; null when absent (older versions). */
        val cvEditedAt: Long? = null
    )

    fun uid(): String? = FirebaseAuth.getInstance().currentUser?.uid?.takeIf { it.isNotBlank() }

    private fun profileDoc(uid: String) = FirebaseFirestore.getInstance().collection("crew_jobs").document(uid)

    /** [cv] null = write only looking/categories. [onDone] gets true once the write is confirmed. */
    fun syncProfile(
        cv: CrewCv?, cvEditedAt: Long?, looking: Boolean, categories: Set<CrewJobCategory>,
        onDone: (Boolean) -> Unit = {}
    ) {
        val uid = uid() ?: return onDone(false)
        val payload = CrewJobsPayload.build(cv, looking, categories, FieldValue.serverTimestamp(), cvEditedAt)
        profileDoc(uid).set(payload, SetOptions.merge())
            .addOnSuccessListener { onDone(true) }
            .addOnFailureListener {
                Log.w(TAG, "Profile sync failed: ${it.message}")
                onDone(false)
            }
    }

    @Suppress("UNCHECKED_CAST")
    fun fetchProfile(onResult: (RemoteProfile?) -> Unit) {
        val uid = uid() ?: return onResult(null)
        // Server only: a cached copy is not proof of what the cloud holds (same as iOS).
        profileDoc(uid).get(Source.SERVER)
            .addOnSuccessListener { snap ->
                if (!snap.exists()) return@addOnSuccessListener onResult(RemoteProfile(CrewCv(), false, emptySet(), exists = false))
                val cv = CrewJobsPayload.parseCv(snap.get("cv") as? Map<String, Any?>)
                val cats = (snap.get("categories") as? List<*>).orEmpty()
                    .mapNotNull { CrewJobCategory.fromRaw(it as? String) }.toSet()
                onResult(RemoteProfile(
                    cv, snap.getBoolean("activelyLooking") ?: false, cats,
                    cvEditedAt = (snap.get("cvEditedAt") as? Number)?.toLong()
                ))
            }
            .addOnFailureListener {
                Log.w(TAG, "Profile fetch failed: ${it.message}")
                onResult(null)
            }
    }

    // ---- Archive ----

    fun uploadDocument(item: CrewArchiveItem, bytes: ByteArray, onDone: (String?) -> Unit) {
        val uid = uid() ?: return onDone(null)
        val path = "crew_job_docs/$uid/${item.id}"
        val meta = StorageMetadata.Builder().setContentType(item.contentType).build()
        FirebaseStorage.getInstance().reference.child(path).putBytes(bytes, meta)
            .addOnSuccessListener {
                val kind = CrewArchiveKind.fromRaw(item.kind)
                val data = hashMapOf<String, Any?>(
                    "kind" to item.kind,
                    "title" to item.title,
                    "storagePath" to path,
                    "contentType" to item.contentType,
                    "sensitivity" to if (kind.isSensitive) "sensitive" else "standard",
                    "createdAt" to Timestamp(java.util.Date(item.createdAt)),
                    "updatedAt" to Timestamp(java.util.Date(item.updatedAt)),
                    "expiresAt" to item.expiresAt?.let { Timestamp(java.util.Date(it)) }
                )
                profileDoc(uid).collection("documents").document(item.id).set(data, SetOptions.merge())
                    .addOnSuccessListener { onDone(path) }
                    .addOnFailureListener {
                        Log.w(TAG, "Document metadata failed: ${it.message}")
                        onDone(path)
                    }
            }
            .addOnFailureListener {
                // Local file kept; the item simply stays without a cloud copy.
                Log.w(TAG, "Document upload failed: ${it.message}")
                onDone(null)
            }
    }

    fun deleteDocument(item: CrewArchiveItem) {
        val uid = uid() ?: return
        item.storagePath?.let { path ->
            FirebaseStorage.getInstance().reference.child(path).delete()
                .addOnFailureListener { Log.w(TAG, "Document file delete failed: ${it.message}") }
        }
        profileDoc(uid).collection("documents").document(item.id).delete()
            .addOnFailureListener { Log.w(TAG, "Document metadata delete failed: ${it.message}") }
    }

    // ---- CV photo ----

    fun uploadPhoto(bytes: ByteArray, onDone: (String?) -> Unit) {
        val uid = uid() ?: return onDone(null)
        val path = "crew_job_docs/$uid/cv_photo"
        val meta = StorageMetadata.Builder().setContentType("image/jpeg").build()
        FirebaseStorage.getInstance().reference.child(path).putBytes(bytes, meta)
            .addOnSuccessListener { onDone(path) }
            .addOnFailureListener {
                Log.w(TAG, "Photo upload failed: ${it.message}")
                onDone(null)
            }
    }

    fun deletePhoto(path: String) {
        if (path.isEmpty() || uid() == null) return
        FirebaseStorage.getInstance().reference.child(path).delete()
            .addOnFailureListener { Log.w(TAG, "Photo delete failed: ${it.message}") }
    }

    fun downloadFile(path: String, target: File, onDone: (Boolean) -> Unit) {
        if (uid() == null) return onDone(false)
        FirebaseStorage.getInstance().reference.child(path).getFile(target)
            .addOnSuccessListener { onDone(true) }
            .addOnFailureListener {
                Log.w(TAG, "Download failed: ${it.message}")
                target.delete()
                onDone(false)
            }
    }

    // ---- Job matches ----

    private fun millis(v: Any?): Long? = (v as? Timestamp)?.toDate()?.time

    @Suppress("UNCHECKED_CAST")
    private fun strings(v: Any?): List<String> = (v as? List<*>).orEmpty().mapNotNull { it as? String }

    fun postingFrom(id: String, d: Map<String, Any?>): CrewJobPosting = CrewJobPosting(
        id = id,
        title = d["title"] as? String ?: "",
        company = d["company"] as? String ?: "",
        location = d["location"] as? String ?: "",
        url = d["url"] as? String ?: "",
        applyUrl = d["applyUrl"] as? String ?: "",
        applyEmail = (d["applyEmail"] as? String)?.takeIf { it.isNotBlank() },
        source = d["source"] as? String ?: "",
        descriptionSnippet = d["descriptionSnippet"] as? String ?: "",
        positions = strings(d["positions"]),
        aircraftTypes = strings(d["aircraftTypes"]),
        matchReasons = strings(d["matchReasons"]),
        postedAt = millis(d["postedAt"]),
        foundAt = millis(d["foundAt"]),
        status = d["status"] as? String ?: CrewJobPosting.STATUS_NEW,
        statusUpdatedAt = millis(d["statusUpdatedAt"])
    )

    fun listenPostings(onChange: (List<CrewJobPosting>) -> Unit): ListenerRegistration? {
        val uid = uid() ?: return null
        return profileDoc(uid).collection("postings").addSnapshotListener { snap, err ->
            if (err != null) {
                Log.w(TAG, "Postings listener failed: ${err.message}")
                return@addSnapshotListener
            }
            val list = snap?.documents.orEmpty().map { postingFrom(it.id, it.data.orEmpty()) }
            onChange(CrewJobPosting.visibleNewestFirst(list))
        }
    }

    fun fetchPosting(id: String, onResult: (CrewJobPosting?) -> Unit) {
        val uid = uid() ?: return onResult(null)
        profileDoc(uid).collection("postings").document(id).get()
            .addOnSuccessListener { snap -> onResult(snap.data?.let { postingFrom(snap.id, it) }) }
            .addOnFailureListener { onResult(null) }
    }

    /** The owner may update only `status` and `statusUpdatedAt` (Firestore rules enforce it). */
    fun setPostingStatus(id: String, status: String, onDone: (Boolean) -> Unit = {}) {
        val uid = uid() ?: return onDone(false)
        profileDoc(uid).collection("postings").document(id)
            .update(mapOf("status" to status, "statusUpdatedAt" to FieldValue.serverTimestamp()))
            .addOnSuccessListener { onDone(true) }
            .addOnFailureListener {
                Log.w(TAG, "Status update failed: ${it.message}")
                onDone(false)
            }
    }
}
