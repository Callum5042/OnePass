package com.onepass

import android.app.Application
import com.onepass.services.AndroidVaultDocumentStore
import com.onepass.services.RecoverableVaultStore
import com.onepass.services.VaultRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class OnePassApplication : Application() {
    internal val vaultStore by lazy {
        RecoverableVaultStore(AndroidVaultDocumentStore(contentResolver), noBackupFilesDir.resolve("vault-saves"))
    }
    val vaultRepository by lazy { VaultRepository(vaultStore) }

    /** For vault work that must not be cancelled when the activity that started it finishes. */
    val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
}
