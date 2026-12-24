package com.freemaf.agent;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertFalse;

class AutomationLoopPlanSectionTest {

    @Test
    void planSectionInjectsBodyWhenPresent() {
        String body = "### PLAN\nStep 1";
        String section = AutomationLoop.planSection(body);
        assertTrue(section.contains("PLAN.md is included below in this same prompt"), "injection instruction");
        assertTrue(section.contains("### PLAN.md"), "header");
        assertTrue(section.contains(body), "body");
        assertFalse(section.contains("not available"), "no fallback notice");
    }

    @Test
    void planSectionEmitsNoticeWhenBlank() {
        String section = AutomationLoop.planSection("   ");
        assertTrue(section.contains("not available in this prompt"), "explicit notice");
        assertTrue(section.contains("generate a PS script with Get-Content"), "fetch instruction");
        assertFalse(section.contains("### PLAN.md"), "no empty header");
    }

    @Test
    void planSectionEmitsNoticeWhenNull() {
        String section = AutomationLoop.planSection(null);
        assertTrue(section.contains("not available in this prompt"), "explicit notice");
        assertTrue(section.contains("generate a PS script with Get-Content"), "fetch instruction");
        assertFalse(section.contains("### PLAN.md"), "no empty header");
    }
}
