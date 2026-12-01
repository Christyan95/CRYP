package br.com.cryp.app

import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import android.view.View
import android.view.WindowManager
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Validacao em runtime no dispositivo real (RN-12 / RN-13 / ADR-006):
 * - Comprova 0 permissoes declaradas via PackageManager e allowBackup = false.
 * - Comprova FLAG_SECURE, filterTouchesWhenObscured, anti-Autofill,
 *   anti-ContentCapture e ACCESSIBILITY_DATA_SENSITIVE (API 34+) na MainActivity viva.
 * - Nao cria, altera ou remove `vault.bin` do usuario.
 */
@RunWith(AndroidJUnit4::class)
class RuntimeSecurityHardeningTest {

    @Test
    fun installedPackageDeclaresStrictlyZeroPermissionsAndDisablesBackup() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val pkgInfo = readPackageInfoWithPermissions(context.packageManager, context.packageName)

        val requested = pkgInfo.requestedPermissions.orEmpty()
        assertTrue(
            "Politica ADR-006 violada: esperado 0 permissoes, encontradas=${requested.joinToString()}",
            requested.isEmpty(),
        )

        val appInfo = requireNotNull(pkgInfo.applicationInfo) {
            "ApplicationInfo ausente para ${context.packageName}"
        }
        assertEquals(
            "android:allowBackup deve estar desabilitado em runtime (RN-12)",
            0,
            appInfo.flags and ApplicationInfo.FLAG_ALLOW_BACKUP,
        )
    }

    @Test
    fun mainActivityAppliesFlagSecureTapjackingAutofillAndAccessibilityHardening() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val windowFlags = activity.window.attributes.flags
                assertTrue(
                    "FLAG_SECURE ausente na MainActivity (RN-13)",
                    (windowFlags and WindowManager.LayoutParams.FLAG_SECURE) != 0,
                )

                val decor = activity.window.decorView
                assertTrue(
                    "filterTouchesWhenObscured deve estar ativo contra tapjacking (RN-13 / ADR-006)",
                    decor.filterTouchesWhenObscured,
                )
                assertEquals(
                    View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS,
                    decor.importantForAutofill,
                )
                assertEquals(
                    View.IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS,
                    decor.importantForContentCapture,
                )
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    assertTrue(
                        "ACCESSIBILITY_DATA_SENSITIVE_YES obrigatorio no Android 14+ (RN-13)",
                        decor.isAccessibilityDataSensitive(),
                    )
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun readPackageInfoWithPermissions(
        pm: PackageManager,
        packageName: String,
    ): PackageInfo {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageInfo(
                packageName,
                PackageManager.PackageInfoFlags.of(PackageManager.GET_PERMISSIONS.toLong()),
            )
        } else {
            pm.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS)
        }
    }
}
