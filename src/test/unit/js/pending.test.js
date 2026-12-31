/*
 * 役割: S-4 申請中の申請の一覧の表示を確かめる。共通の動き(ログアウト、失敗など)は common.test.js にある。
 * 存在理由: 並び順、金額の形、文字のままの表示が、画面の決まりのとおりであるため。
 */
"use strict";

const test = require("node:test");
const assert = require("node:assert");
const s = require("./support/screen.js");

async function openList(items) {
  return s.opened("S-4",
    { routes: s.routes(["APPROVER"], { "GET /api/applications/pending": s.reply(200, items) }) });
}

test("S-4: 番号の数の小さい順に並べ、番号、申請者、金額、内容、申請した日時を出す", async () => {
  const page = await openList([s.item(100, { amount: 3480, appliedAt: "2026-12-31T15:00:00Z" }), s.item(9),
    s.item(11, { applicantName: "高橋", appliedAt: null })]);

  // 申請した日時は日本時間。残っていない申請は「記録なし」
  assert.deepStrictEqual(page.rows(), [
    ["9", "鈴木", "100円", "電車", "2026-12-20 09:00"],
    ["11", "高橋", "100円", "電車", "記録なし"],
    ["100", "鈴木", "3,480円", "電車", "2027-01-01 00:00"]
  ]);
  assert.deepStrictEqual(Array.from(page.document.querySelectorAll("#rows a"), (link) => link.getAttribute("href")),
    ["/s5-detail.html?id=9", "/s5-detail.html?id=11", "/s5-detail.html?id=100"]);
  assert.deepStrictEqual(page.controls(), [page.button("logout-form")]);
});

test("S-4: 申請がなければ、表を出さずに、ないことを出す", async () => {
  const page = await openList([]);

  assert.strictEqual(page.visible("table"), false);
  assert.strictEqual(page.shown("empty"), "申請中の申請はありません。");
});

test("S-4: 申請者の名前と内容は、画面の部品にせず、文字のまま出す", async () => {
  const page = await openList([s.item(1, { applicantName: "<b>x</b>", content: "<img src=x onerror=alert(1)>" })]);

  assert.deepStrictEqual(page.rows()[0].slice(1, 4),
    ["<b>x</b>", "100円", "<img src=x onerror=alert(1)>"]);
  assert.strictEqual(page.document.querySelector("#rows b, #rows img"), null);
});
