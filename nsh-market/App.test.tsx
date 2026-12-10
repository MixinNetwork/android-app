import { expect, open, test } from "nsh/test";

test("renders crypto trending markets and switches tabs", async () => {
  const app = await open("./App.tsx");
  expect(app.texts()).toContain("Crypto");
  expect(app.texts()).toContain("BTC");
  expect(app.texts()).toContain("ETH");

  // Switch to Perpetual tab
  await app.press("Perpetual");
  expect(app.texts()).toContain("40x");

  // Switch to Indicator tab
  await app.press("Indicator");
  expect(app.texts()).toContain("Global Market Cap");
  expect(app.texts()).toContain("Bitcoin Dominance");

  // Switch back to Stocks
  await app.press("Stocks");
  expect(app.texts()).toContain("NVDAx");
});
