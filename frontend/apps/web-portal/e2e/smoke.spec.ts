import { expect, test, type Page } from "@playwright/test";
import { writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";

async function login(page: Page, user: string, password: string) {
  await page.goto("/login");
  await page.getByLabel("Username").fill(user);
  await page.getByLabel("Password").fill(password);
  await page.getByRole("button", { name: "Sign in" }).click();
  await expect(page.getByText("Welcome")).toBeVisible();
}

test("folders are trimmed by permissions", async ({ page }) => {
  await login(page, "carol", "Passw0rd!");
  await page.getByRole("link", { name: "Folders" }).click();
  await expect(page.getByRole("link", { name: "Engineering" })).toBeVisible();
  await expect(page.getByRole("link", { name: "Finance" })).toHaveCount(0);
});

test("upload, process and find a document", async ({ page }) => {
  const word = `e2e${Date.now()}`;
  const file = join(tmpdir(), `${word}.txt`);
  writeFileSync(file, `End-to-end test document containing the marker ${word}.`);
  await login(page, "alice", "Passw0rd!");
  await page.getByRole("link", { name: "Folders" }).click();
  await page.getByRole("link", { name: "Finance" }).click();
  await page.locator("input[type=file]").setInputFiles(file);
  await page.getByRole("link", { name: "Uploads" }).click();
  await expect(page.getByText("Completed")).toBeVisible({ timeout: 30_000 });
  await expect.poll(async () => {
    await page.getByLabel("Search", { exact: true }).fill(word);
    await page.keyboard.press("Enter");
    return page.getByRole("link", { name: `${word}.txt` }).count();
  }, { timeout: 30_000 }).toBeGreaterThan(0);
});

test("admin sees the administration overview", async ({ page }) => {
  await login(page, "admin", "admin123");
  await page.getByRole("link", { name: "Overview" }).click();
  await expect(page.getByText("Storage by department")).toBeVisible();
});
