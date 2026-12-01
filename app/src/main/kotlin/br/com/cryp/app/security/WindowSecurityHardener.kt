package br.com.cryp.app.security

import android.app.Activity
import android.os.Build
import android.view.View
import android.view.WindowManager

/**
 * Blindagem de janela e arvore de Views contra captura, leitura lateral e tapjacking (RN-13).
 * Opera com EXATAMENTE ZERO permissoes no AndroidManifest.xml (decisao congelada ADR-006).
 */
object WindowSecurityHardener {

    fun applyToWindow(activity: Activity) {
        activity.window.setFlags(
            WindowManager.LayoutParams.FLAG_SECURE,
            WindowManager.LayoutParams.FLAG_SECURE,
        )
    }

    fun applyToRootView(rootView: View) {
        rootView.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            rootView.importantForContentCapture = View.IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            rootView.setAccessibilityDataSensitive(View.ACCESSIBILITY_DATA_SENSITIVE_YES)
        }
        // Defesa contra Tapjacking / janelas flutuantes sobrepostas sem requerer permissoes
        rootView.filterTouchesWhenObscured = true
    }
}
