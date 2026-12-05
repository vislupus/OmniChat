package com.vislupus.omnichat

import android.app.Application
import android.content.Context
import com.vislupus.omnichat.data.repo.PersonaDraft
import com.vislupus.omnichat.util.LocaleHelper
import kotlinx.coroutines.launch

class OmniChatApp : Application() {

    lateinit var container: AppContainer
        private set

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(LocaleHelper.wrap(base))
    }

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        container.appScope.launch {
            // Replies that were streaming when the process died are marked as stopped.
            container.chats.recoverInterruptedMessages()
            seedPersonasOnce()
        }
    }

    /** First run only: a few useful personas in the current UI language. */
    private suspend fun seedPersonasOnce() {
        val s = container.settings
        if (s.current.seededPersonas) return
        if (container.personas.count() == 0) {
            val res = LocaleHelper.wrap(this).resources
            container.personas.insertSeeds(
                listOf(
                    PersonaDraft(res.getString(R.string.seed_persona_assistant_name), "✦", res.getString(R.string.seed_persona_assistant_prompt), null, null, false),
                    PersonaDraft(res.getString(R.string.seed_persona_translator_name), "⇄", res.getString(R.string.seed_persona_translator_prompt), null, 0.3, false),
                    PersonaDraft(res.getString(R.string.seed_persona_coder_name), "{ }", res.getString(R.string.seed_persona_coder_prompt), null, null, false),
                    PersonaDraft(res.getString(R.string.seed_persona_researcher_name), "◎", res.getString(R.string.seed_persona_researcher_prompt), null, null, true),
                ),
            )
        }
        s.update { it.copy(seededPersonas = true) }
    }
}

val Context.container: AppContainer get() = (applicationContext as OmniChatApp).container
