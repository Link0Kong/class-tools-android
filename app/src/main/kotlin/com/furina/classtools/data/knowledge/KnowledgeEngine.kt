package com.furina.classtools.data.knowledge

import org.mozilla.javascript.Context
import org.mozilla.javascript.Function
import org.mozilla.javascript.JavaToJSONConverters
import org.mozilla.javascript.Scriptable
import org.mozilla.javascript.ScriptableObject

/** Each reader has its own state. Only the bundled arithmetic/model code is evaluated. */
internal class KnowledgeEngine(source: String) {
    private val scope: Scriptable
    private val model: Scriptable
    private val dispatch: Function

    init {
        val cx = enter()
        try {
            scope = cx.initSafeStandardObjects()
            cx.evaluateString(scope, source, "packaged-knowledge", 1, null)
            model = ScriptableObject.getProperty(scope, "knowledgeNative") as Scriptable
            dispatch = ScriptableObject.getProperty(model, "dispatch") as Function
        } finally {
            Context.exit()
        }
    }

    @Synchronized
    fun send(event: String): String {
        val cx = enter()
        return try {
            Context.toString(dispatch.call(cx, scope, model, arrayOf(event)))
        } finally {
            Context.exit()
        }
    }

    private fun enter(): Context =
        Context.enter().apply {
            languageVersion = Context.VERSION_ES6
            setInterpretedMode(true)
            setJavaToJSONConverter(JavaToJSONConverters.THROW_TYPE_ERROR)
        }
}
