/*
 * 役割: S-2 自分の申請の一覧の表示を確かめる。共通の動き(ログアウト、失敗など)は common.test.js にある。
 * 存在理由: 並び順、金額と日時の形、文字のままの表示が、画面の決まりのとおりであるため。
 */
"use strict";

const test = require("node:test");
const assert = require("node:assert");
const s = require("./support/screen.js");

async function openList(items, roles = ["APPLICANT"]) {
  return s.opened("S-2", { routes: s.routes(roles, { "GET /api/applications/mine": s.reply(200, items) }) });
}

test("S-2: 番号の数の小さい順に並べ、番号、金額、内容、状態、扱った承認者と日時を出す", async () => {
  const page = await openList([
    s.item(10, { amount: 1000000, content: "1行目\n  2行目", status: "REJECTED", handledByName: "佐藤",
      handledAt: "2026-12-31T15:00:00Z" }),
    s.item(2, { amount: 1, status: "APPROVED", handledByName: "佐藤", handledAt: "2026-12-31T14:59:59.999Z" }),
    s.item(9, { amount: 0 })
  ]);

  assert.deepStrictEqual(page.rows(), [
    ["2", "1円", "電車", "承認済み", "佐藤", "2026-12-31 23:59"],
    ["9", "0円", "電車", "申請中", "", ""],
    ["10", "1,000,000円", "1行目\n  2行目", "却下", "佐藤", "2027-01-01 00:00"]
  ]);
  assert.strictEqual(page.visible("table"), true);
  assert.strictEqual(page.visible("empty"), false);
});

test("S-2: 申請の番号は、詳細の画面へのリンクになる", async () => {
  const page = await openList([s.item(9007199254740991), s.item(0)]);

  assert.deepStrictEqual(Array.from(page.document.querySelectorAll("#rows a"), (link) => link.getAttribute("href")),
    ["/s5-detail.html?id=0", "/s5-detail.html?id=9007199254740991"]);
});

test("S-2: 申請がなければ、表を出さずに、ないことを出す", async () => {
  const page = await openList([]);

  assert.strictEqual(page.visible("table"), false);
  assert.strictEqual(page.shown("empty"), "申請はありません。");
});

test("S-2: 内容と承認者の名前は、画面の部品にせず、文字のまま出す", async () => {
  const content = "<script>alert(1)</script><img src=x onerror=alert(2)>";
  const page = await openList([s.item(1, { content: content, status: "APPROVED", handledByName: "<i>y</i>",
    handledAt: "2026-12-01T00:00:00Z" })]);

  assert.strictEqual(page.rows()[0][2], content);
  assert.strictEqual(page.rows()[0][4], "<i>y</i>");
  assert.strictEqual(page.document.querySelector("#rows script, #rows img, #rows i"), null);
});

test("S-2: 取り消しと直しの操作はなく、本文から申請の画面に移れる", async () => {
  const page = await openList([s.item(1)], ["APPLICANT", "APPROVER"]);

  assert.deepStrictEqual(page.controls(), [page.button("logout-form")]);
  assert.strictEqual(page.document.querySelectorAll("#content form, #content input, #content button").length, 0);
  const link = page.document.querySelector("#content p a");
  assert.strictEqual(link.textContent, "経費の申請をする");
  assert.strictEqual(link.getAttribute("href"), "/s3-new-application.html");
});

test("S-2: 一覧の応答の形が決まりと違えば、読み込みの失敗にする", async () => {
  const broken = [null, "x", [null], [s.item(-1)], [s.item(1.5)], [s.item(1, { id: "1" })],
    [s.item(9007199254740992)], [s.item(1, { amount: "1" })], [s.item(1, { amount: -1 })],
    [s.item(1, { content: null })], [s.item(1, { status: "DONE" })], [s.item(1, { status: "toString" })],
    [s.item(1, { handledByName: 1 })], [s.item(1, { handledByName: undefined })],
    [s.item(1, { handledAt: "きのう" })], [s.item(1, { handledAt: 0 })], [s.item(1), {}]];
  for (const body of broken) {
    const page = await openList(body);
    assert.strictEqual(page.shown("load-error"), s.TEXT.loadFailed, JSON.stringify(body));
    assert.strictEqual(page.visible("content"), false, JSON.stringify(body));
    assert.deepStrictEqual(page.rows(), [], JSON.stringify(body));
  }
});
