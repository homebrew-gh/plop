package com.plop.app

import android.content.Context
import com.plop.app.data.db.PlopDatabase
import com.plop.app.data.db.StagedFileManager
import com.plop.app.data.repo.PlopRepository
import com.plop.app.data.session.SessionStore
import com.plop.app.voice.VoiceTranscriber

class PlopContainer(context: Context) {
    private val appContext = context.applicationContext

    val sessionStore: SessionStore = SessionStore(appContext)
    val database: PlopDatabase = PlopDatabase.build(appContext)
    val stagedFiles: StagedFileManager = StagedFileManager(appContext)
    val repository: PlopRepository = PlopRepository(
        context = appContext,
        session = sessionStore,
        db = database,
        stagedFiles = stagedFiles,
    )
    val voiceTranscriber: VoiceTranscriber = VoiceTranscriber(
        context = appContext,
        serverFallback = { wav -> repository.transcribeViaServer(wav) },
    )
}
