/*
 * 役割: S-3 経費の申請の画面の動き(開いたとき、申請の送信、失敗の表示)を確かめる。
 * 存在理由: 数にできないものだけを画面で止め、受け付けるかどうかはサーバーが決めることと、
 * 失敗のときに打ち込んだ値が残ることを確かめるため。
 */
"use strict";

const test = require("node:test");
const assert = require("node:assert");
const s = require("./support/screen.js");

const APPLY = "POST /api/applications";
const AMOUNT_ERROR = "金額は、1円以上 1,000,000円以下の整数で入力してください。";
const CONTENT_ERROR = "内容を、200文字までで入力してください。空白だけでは申請できません。";

async function openForm(changes = {}, options = {}) {
  return s.opened("S-3", Object.assign(
    { routes: s.routes(["APPLICANT"], Object.assign({ [APPLY]: s.reply(201, { id: 7 }) }, changes)) }, options));
}

async function apply(page, amount = "1200", content = "電車") {
  page.type("amount", amount);
  page.type("content-field", content);
  await page.click(page.button("application-form"));
}

/* 失敗のあとは、画面に残り、打ち込んだ値が残って、もう一度押せる */
function assertStays(page, amount = "1200", content = "電車") {
  assert.deepStrictEqual(page.moves, []);
  assert.strictEqual(page.byId("amount").value, amount);
  assert.strictEqual(page.byId("content-field").value, content);
  assert.strictEqual(page.button("application-form").disabled, false);
  assert.deepStrictEqual(page.header(), ["ホーム", "自分の申請の一覧", "ログアウト"]);
  assert.deepStrictEqual(page.storage(), {});
}

test("S-3: 開いたときは、読み込めてから入力の欄と送信のボタンを出す", async () => {
  const held = s.hold();
  const page = await openForm({ "GET /api/me": held.promise });
  assert.strictEqual(page.visible("application-form"), false);
  assert.deepStrictEqual(page.controls(), []);

  held.resolve(s.user(["APPLICANT"]));
  await s.settle();

  assert.strictEqual(page.visible("application-form"), true);
  assert.strictEqual(page.visible("amount-error"), false);
  assert.strictEqual(page.visible("content-error"), false);
  assert.strictEqual(page.byId("amount").getAttribute("type"), "text");
  assert.strictEqual(page.byId("amount").getAttribute("inputmode"), "numeric");
});

test("S-3: 申請は金額を整数にして送り、成功したら番号の印を残して一覧に移る", async () => {
  const page = await openForm();

  await apply(page);

  const sent = page.sent(APPLY);
  assert.strictEqual(sent.length, 1);
  assert.strictEqual(sent[0].headers["X-CSRF-TOKEN"], "token-1");
  assert.strictEqual(sent[0].headers["Content-Type"], "application/json");
  assert.deepStrictEqual(JSON.parse(sent[0].body), { amount: 1200, content: "電車" });
  assert.deepStrictEqual(page.moves, ["assign /s2-my-applications.html"]);
  assert.deepStrictEqual(page.storage(), { "expense.flash": "applied:7" });
});

test("S-3: 前後の空白を除いた半角の数字は、範囲にかかわらず数にして送る", async () => {
  const cases = [["1", 1], ["0", 0], [" 5 ", 5], ["　8　", 8], ["007", 7], ["1000000", 1000000],
    ["1000001", 1000001], ["9007199254740991", 9007199254740991]];
  for (const [typed, value] of cases) {
    const page = await openForm();
    await apply(page, typed);
    assert.strictEqual(page.sent(APPLY).length, 1, typed);
    assert.strictEqual(JSON.parse(page.sent(APPLY)[0].body).amount, value, typed);
  }
});

test("S-3: 数にできない金額は送らず、欄の近くに知らせて、欄を選ぶ", async () => {
  const page = await openForm();
  for (const typed of ["", "   ", "１２", "+1", "-1", "1e3", "1.5", "1,000", "1 000", "0x10", "abc",
    "9007199254740992"]) {
    await apply(page, typed);
    assert.strictEqual(page.shown("amount-error"), AMOUNT_ERROR, typed);
    assert.strictEqual(page.byId("amount").getAttribute("aria-invalid"), "true", typed);
    assert.strictEqual(page.document.activeElement, page.byId("amount"), typed);
    assertStays(page, typed);
  }
  assert.strictEqual(page.sent(APPLY).length, 0);
});

test("S-3: 内容は、打ち込んだまま送る(空、空白だけ、200文字を超えるものも、判定はサーバー)", async () => {
  for (const content of ["", "  　 ", "1行目\n 2行目 ", "a".repeat(201), "<b>x</b>"]) {
    const page = await openForm();
    await apply(page, "1", content);
    assert.strictEqual(JSON.parse(page.sent(APPLY)[0].body).content, content, JSON.stringify(content));
  }
});

test("S-3: 入力が正しくない欄の近くに文を出し、打ち込んだ値を残して、次の送信で消す", async () => {
  const page = await openForm();
  for (const fields of [["amount"], ["content"], ["amount", "content"]]) {
    page.set(APPLY, s.reply(400, { code: "E-7", message: "m", fields: fields }));
    await apply(page);
    assert.strictEqual(page.shown("amount-error"), fields.includes("amount") ? AMOUNT_ERROR : null);
    assert.strictEqual(page.shown("content-error"), fields.includes("content") ? CONTENT_ERROR : null);
    assert.strictEqual(page.byId("content-field").hasAttribute("aria-invalid"), fields.includes("content"));
    assert.strictEqual(page.byId("amount").hasAttribute("aria-invalid"), fields.includes("amount"));
    assert.strictEqual(page.visible("message"), false);
    assertStays(page);
  }
  page.set(APPLY, s.reply(500, { inquiryId: "q" }));
  await apply(page);
  assert.strictEqual(page.visible("amount-error"), false);
  assert.strictEqual(page.visible("content-error"), false);
  assert.strictEqual(page.byId("content-field").hasAttribute("aria-invalid"), false);
});

test("S-3: 送信できなかったときは決まった文を出し、通信の失敗と読めない応答では一覧で確かめるように添える", async () => {
  const unknown = s.TEXT.unknown + s.TEXT.checkList;
  const cases = [
    { answer: s.error(403, "E-3", "その操作はできません。"), sentence: "その操作はできません。" },
    { answer: s.error(413, "E-9", s.TEXT.tooLong), sentence: s.TEXT.tooLong },
    { answer: s.reply(500, { inquiryId: "q-2" }), sentence: s.TEXT.server + "q-2" },
    { answer: s.networkFailure(), sentence: unknown },
    { answer: s.unreadableBody(201), sentence: unknown },
    { answer: s.raw(201, "x"), sentence: unknown },
    { answer: s.reply(201, {}), sentence: unknown },
    { answer: s.reply(201, { id: "7" }), sentence: unknown },
    { answer: s.reply(201, { id: -1 }), sentence: unknown },
    { answer: s.reply(200, { id: 7 }), sentence: unknown },
    { answer: s.reply(403, { code: "E-3" }), sentence: unknown },
    { answer: s.reply(400, { code: "E-7", fields: [] }), sentence: unknown },
    { answer: s.raw(418, ""), sentence: unknown }
  ];
  const page = await openForm();
  for (const target of cases) {
    page.set(APPLY, target.answer);
    await apply(page);
    assert.strictEqual(page.shown("message"), target.sentence, JSON.stringify(target.answer));
    assertStays(page);
  }
});

test("S-3: ログインしていない(E-2)という応答では、S-1 に移る", async () => {
  const page = await openForm({ [APPLY]: s.error(401, "E-2") });

  await apply(page);

  assert.deepStrictEqual(page.moves, ["replace /index.html"]);
});

test("S-3: E-1 は、合言葉を受け取り直して送り直しを促し、打ち込んだ値を残す", async () => {
  const page = await openForm({ [APPLY]: s.error(403, "E-1") });
  page.set("GET /api/csrf-token", s.csrfReply("token-2"));

  await apply(page);

  assert.strictEqual(page.sent(APPLY).length, 1);
  assert.strictEqual(page.shown("message"), s.TEXT.sendAgain);
  assertStays(page);
  page.set(APPLY, s.reply(201, { id: 8 }));
  await page.click(page.button("application-form"));
  assert.strictEqual(page.sent(APPLY)[1].headers["X-CSRF-TOKEN"], "token-2");
});

test("S-3: E-1 のあと、ログインの状態が消えていれば S-1 に移る", async () => {
  const page = await openForm({ [APPLY]: s.error(403, "E-1") });
  page.set("GET /api/me", s.error(401, "E-2"));

  await apply(page);

  assert.deepStrictEqual(page.moves, ["replace /index.html"]);
});

test("S-3: 続けて押しても、要求は1回", async () => {
  const held = s.hold();
  const page = await openForm({ [APPLY]: held.promise });

  await apply(page);
  assert.strictEqual(page.button("application-form").disabled, true);
  await page.click(page.button("application-form"));
  await page.submit("application-form");

  assert.strictEqual(page.sent(APPLY).length, 1);
  held.resolve(s.reply(201, { id: 7 }));
  await s.settle();
  assert.deepStrictEqual(page.moves, ["assign /s2-my-applications.html"]);
});

test("S-3: 保存場所に書けないときも、結果を出さないだけで一覧に移る", async () => {
  const storages = [
    () => {
      throw new Error("denied");
    },
    () => ({
      getItem: () => null,
      removeItem: () => {},
      setItem: () => {
        throw new Error("full");
      }
    })
  ];
  for (const storage of storages) {
    const page = await openForm({}, { storage: storage });
    await apply(page);
    assert.deepStrictEqual(page.moves, ["assign /s2-my-applications.html"]);
  }
});

test("S-3: 打ち込んだ値を、URL と保存場所に置かない", async () => {
  const page = await openForm();

  await apply(page, "4321", "secretcontent");

  for (const request of page.requests) {
    assert.strictEqual(/secretcontent|4321/.test(request.url), false);
  }
  assert.strictEqual(/secretcontent|4321/.test(page.moves.join() + JSON.stringify(page.storage())), false);
});
