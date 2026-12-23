package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class ProjectDesignSystemTest {
    @Test fun wcagContrastMathAndExportGuard() {
        assertEquals(21.0,designContrast("#000000","#FFFFFF"),.00001)
        assertEquals(1.0,designContrast("#888888","#888888"),.00001)
        assertTrue(ProjectThemePalette().acceptable())
        val bad=ProjectThemePalette(primary="#CCCCCC",onPrimary="#FFFFFF")
        assertFalse(bad.acceptable())
        assertTrue(runCatching { bad.webDesignSystem() }.isFailure)
        assertTrue(runCatching { bad.composeDesignSystem("com.example.app") }.isFailure)
        assertTrue(runCatching { ProjectThemePalette(primary="#123;{}") }.isFailure)
    }
    @Test fun reusableTokensAndComponentSourceReflectSelectedValues() {
        val p=ProjectThemePalette("#000000","#FFFFFF","#FFFFFF","#000000",18,20,18,32)
        val css=p.webDesignSystem()
        assertTrue(css.contains("--astra-radius: 18px"))
        assertTrue(css.contains("--astra-body: 1.125rem"))
        assertTrue(css.contains("--astra-heading: 2.0rem"))
        assertTrue(css.contains(".astra-button:focus-visible"))
        val compose=p.composeDesignSystem("com.example.app")
        assertTrue(compose.startsWith("package com.example.app"))
        assertTrue(compose.contains("Color(0xFF000000)"))
        assertTrue(compose.contains("val spacing = 20.dp"))
        assertTrue(compose.contains("fontSize = 32.sp"))
        assertTrue(compose.contains("fun AstraProjectButton"))
        assertTrue(compose.contains("minHeight = 48.dp"))
        assertTrue(runCatching { p.composeDesignSystem("com.example\nimport.foo") }.isFailure)
        assertTrue(runCatching { p.composeDesignSystem("com.class") }.isFailure)
    }
}
