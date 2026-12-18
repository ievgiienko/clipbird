package com.secureclipboard.e2e;

import com.microsoft.playwright.*;
import com.microsoft.playwright.options.WaitForSelectorState;
import com.secureclipboard.TestRedisConfig;
import com.secureclipboard.e2e.helper.ClipboardActions;
import org.junit.jupiter.api.*;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestRedisConfig.class)
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class TextClipboardE2ETest {

    @LocalServerPort
    int port;

    Playwright playwright;
    Browser browser;
    String baseUrl;

    static final String PASSWORD = "TestPassword123!";

    @BeforeAll
    void setupBrowser() {
        baseUrl = "http://localhost:" + port;
        playwright = Playwright.create();
        browser = playwright.chromium().launch(
                new BrowserType.LaunchOptions().setHeadless(true));
    }

    @AfterAll
    void teardownBrowser() {
        if (browser != null) browser.close();
        if (playwright != null) playwright.close();
    }

    // Verifies that a new clipboard can be created through the UI and a valid clipboard code is displayed.
    @Test
    @DisplayName("Create clipboard")
    void createClipboard() {
        BrowserContext context = browser.newContext();
        try {
            Page page = context.newPage();

            String code = ClipboardActions.createClipboard(page, baseUrl, PASSWORD);

            assertNotNull(code);
            assertFalse(code.isBlank());

            assertTrue(page.isVisible("#clipboard-unlocked"));
            assertTrue(page.textContent("#clipboard-id").contains(code));

        } finally {
            context.close();
        }
    }

    // Verifies that an existing clipboard can be opened through the UI using a valid code and password.
    @Test
    @DisplayName("Open clipboard")
    void openClipboard() {
        BrowserContext sourceContext = browser.newContext();
        BrowserContext targetContext = browser.newContext();

        try {
            Page source = sourceContext.newPage();
            Page target = targetContext.newPage();

            String code = ClipboardActions.createClipboard(source, baseUrl, PASSWORD);

            ClipboardActions.openClipboard(target, baseUrl, code, PASSWORD);

            assertTrue(target.isVisible("#clipboard-unlocked"));
            assertEquals(code, target.textContent("#clipboard-id").trim());

        } finally {
            sourceContext.close();
            targetContext.close();
        }
    }

    // Verifies that clipboard text is stored and comes back for a device that opens the
    // clipboard afterwards, which loads it from the server instead of receiving a live update.
    @Test
    @DisplayName("Update clipboard text")
    void updateClipboardText() {
        BrowserContext context = browser.newContext();
        BrowserContext reopenedContext = browser.newContext();

        try {
            Page page = context.newPage();

            String code = ClipboardActions.createClipboard(page, baseUrl, PASSWORD);

            String text = "Updated clipboard text";

            Locator textArea = page.locator("#clipboard-text");
            textArea.click();
            textArea.pressSequentially(text);

            // Wait longer than the frontend debounce (500 ms)
            page.waitForTimeout(1500);

            assertEquals(text, textArea.inputValue());

            Page reopened = reopenedContext.newPage();
            ClipboardActions.openClipboard(reopened, baseUrl, code, PASSWORD);

            reopened.waitForFunction(
                    "expected => document.getElementById('clipboard-text').value === expected",
                    text,
                    new Page.WaitForFunctionOptions().setTimeout(30_000)
            );

            assertEquals(
                    text,
                    reopened.locator("#clipboard-text").inputValue()
            );

        } finally {
            context.close();
            reopenedContext.close();
        }
    }

    // Verifies that text entered on one connected device is synchronized to another device in real time.
    @Test
    @DisplayName("Synchronize text between devices")
    void synchronizeTextBetweenDevices() {
        BrowserContext sourceContext = browser.newContext();
        BrowserContext targetContext = browser.newContext();

        try {
            Page source = sourceContext.newPage();
            Page target = targetContext.newPage();

            String code = ClipboardActions.createClipboard(source, baseUrl, PASSWORD);
            ClipboardActions.openClipboard(target, baseUrl, code, PASSWORD);

            String text = "Hello from Playwright!";

            Locator sourceText = source.locator("#clipboard-text");
            sourceText.click();
            sourceText.pressSequentially(text);

            // Wait longer than the frontend debounce (500 ms)
            source.waitForTimeout(1500);

            target.waitForFunction(
                    "expected => document.getElementById('clipboard-text').value === expected",
                    text,
                    new Page.WaitForFunctionOptions().setTimeout(30_000)
            );

            assertEquals(
                    text,
                    target.locator("#clipboard-text").inputValue()
            );

        } finally {
            sourceContext.close();
            targetContext.close();
        }
    }

    // Verifies that a clipboard can be permanently deleted through the UI after user confirmation.
    @Test
    @DisplayName("Delete clipboard")
    void deleteClipboard() {
        BrowserContext context = browser.newContext();
        try {
            Page page = context.newPage();

            ClipboardActions.createClipboard(page, baseUrl, PASSWORD);

            page.click("#btn-delete");

            page.waitForSelector("#confirm-delete-modal");

            page.click("#btn-confirm-delete");

            page.waitForSelector("#deleted-overlay");

            assertTrue(page.isVisible("#deleted-overlay"));
            assertTrue(page.textContent("#deleted-overlay")
                    .contains("Clipboard Deleted"));

        } finally {
            context.close();
        }
    }

    // Verifies dashboard deletion confirmation, cancellation, and permanent deletion.
    @Test
    @DisplayName("Delete clipboard from dashboard with confirmation")
    void deleteClipboardFromDashboard() {
        BrowserContext context = browser.newContext();

        try {
            Page page = context.newPage();
            String email = "dashboard-delete-" +
                    java.util.UUID.randomUUID() + "@test.com";

            page.navigate(baseUrl + "/register");
            ClipboardActions.fillForm(page,
                    "#reg-email", email,
                    "#reg-password", PASSWORD,
                    "#reg-password-confirm", PASSWORD);
            page.click("#btn-register");
            page.waitForURL(url -> url.contains("/dashboard"));

            String code = ClipboardActions.createClipboard(page, baseUrl, PASSWORD);

            page.navigate(baseUrl + "/dashboard");

            Locator card = page.locator(
                    ".clipboard-card[data-code='" + code + "']"
            );
            card.waitFor();

            card.locator("button[data-delete-code]").click();

            assertTrue(page.locator("#confirm-delete-modal").isVisible());

            page.locator("#btn-cancel-delete").click();

            page.locator("#confirm-delete-modal").waitFor(
                    new Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN)
            );
            assertTrue(card.isVisible(), "Clipboard should remain after cancellation");

            card.locator("button[data-delete-code]").click();

            assertTrue(page.locator("#confirm-delete-modal").isVisible());

            page.locator("#btn-confirm-delete").click();

            card.waitFor(
                    new Locator.WaitForOptions().setState(WaitForSelectorState.DETACHED)
            );

            assertEquals(0, page.locator(
                    ".clipboard-card[data-code='" + code + "']"
            ).count());

        } finally {
            context.close();
        }
    }
}
