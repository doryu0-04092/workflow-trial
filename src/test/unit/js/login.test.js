/*
 * 役割: S-1 ログインの画面の動き(開いたとき、ログインの送信、失敗の表示)を確かめる。
 * 存在理由: 合言葉の受け取り、役割に応じた移り先、理由を明かさない失敗の表示が、仕様のとおりであるため。
 */
"use strict";

const test = require("node:test");
const assert = require("node:assert");
const s = require("./support/screen.js");

const TYPED_NAME = "yamada";
const TYPED_PHRASE = "typed-phrase-value";

async function openLogin(changes = {}, options = {}) {
  return s.opened("S-1", Object.assign({
    routes: Object.assign({ "GET /api/csrf-token": s.csrfReply(),
      "POST /api/login": s.reply(200, { displayName: "山田", roles: ["APPLICANT"] }) }, changes)
  }, options));
}

async function send(page, name = TYPED_NAME, phrase = TYPED_PHRASE) {
  page.type("loginName", name);
  page.type("password", phrase);
  await page.click(page.button("login-form"));
}

/* 失敗のあとは、画面に残り、打ち込んだ値が残って、もう一度押せる */
function assertStays(page) {
  assert.deepStrictEqual(page.moves, []);
  assert.strictEqual(page.byId("loginName").value, TYPED_NAME);
  assert.strictEqual(page.byId("password").value, TYPED_PHRASE);
  assert.strictEqual(page.button("login-form").disabled, false);
}

test("S-1: 開いたときは、合言葉を受け取ってから欄を出し、自分の情報は確かめない", async () => {
  const held = s.hold();
  const page = await openLogin({ "GET /api/csrf-token": held.promise }, { flash: "applied:1" });
  assert.deepStrictEqual(page.controls(), []);
  assert.deepStrictEqual(page.storage(), {});

  held.resolve(s.csrfReply());
  await s.settle();

  assert.strictEqual(page.visible("login-form"), true);
  assert.strictEqual(page.visible("load-error"), false);
  assert.deepStrictEqual(page.keys(), ["GET /api/csrf-token"]);
});

test("S-1: 合言葉を受け取れなければ、読み込みの失敗の文だけを出す", async () => {
  const failures = [s.networkFailure(), s.unreadableBody(200), s.reply(500, { inquiryId: "q" }),
    s.raw(200, "<html>"), s.reply(200, {}), s.reply(200, { token: "", headerName: "h" })];
  for (const failure of failures) {
    const page = await openLogin({ "GET /api/csrf-token": failure });
    assert.strictEqual(page.shown("load-error"), s.TEXT.loadFailed, JSON.stringify(failure));
    assert.deepStrictEqual(page.controls(), [], JSON.stringify(failure));
  }
});

test("S-1: ログインは、打ち込んだままの値を、合言葉をヘッダーに付けて送る", async () => {
  const page = await openLogin();

  await send(page, " yamada ", " a b ");

  const sent = page.sent("POST /api/login");
  assert.strictEqual(sent.length, 1);
  assert.strictEqual(sent[0].headers["X-CSRF-TOKEN"], "token-1");
  assert.strictEqual(sent[0].headers["Content-Type"], "application/json");
  // 前後の空白は削らない(API-1 の「入力の扱い」)
  const body = JSON.parse(sent[0].body);
  assert.deepStrictEqual(Object.keys(body), ["loginName", "password"]);
  assert.strictEqual(body.loginName, " yamada ");
  assert.strictEqual(body.password, " a b ");
});

test("S-1: 成功したら、役割のホームに移り、打ち込んだパスワードと印を残さない", async () => {
  const cases = [
    { roles: ["APPLICANT"], home: "/s2-my-applications.html" },
    { roles: ["APPROVER"], home: "/s4-pending.html" },
    { roles: ["APPLICANT", "APPROVER"], home: "/s2-my-applications.html" },
    { roles: ["APPROVER", "APPLICANT"], home: "/s2-my-applications.html" }
  ];
  for (const target of cases) {
    const page = await openLogin({ "POST /api/login": s.reply(200, { displayName: "a", roles: target.roles }) });
    page.window.sessionStorage.setItem("expense.flash", "applied:1");

    await send(page);

    assert.deepStrictEqual(page.moves, ["assign " + target.home]);
    assert.strictEqual(page.byId("password").value, "");
    assert.deepStrictEqual(page.storage(), {});
    assert.strictEqual(page.requests.some((request) => request.url.includes(TYPED_PHRASE)), false);
  }
});

test("S-1: 続けて押しても、要求は1回", async () => {
  const held = s.hold();
  const page = await openLogin({ "POST /api/login": held.promise });

  await send(page);
  assert.strictEqual(page.button("login-form").disabled, true);
  await page.click(page.button("login-form"));
  await page.submit("login-form");

  assert.strictEqual(page.sent("POST /api/login").length, 1);
  held.resolve(s.reply(200, { displayName: "a", roles: ["APPROVER"] }));
  await s.settle();
  assert.deepStrictEqual(page.moves, ["assign /s4-pending.html"]);
});

test("S-1: ログインできなかったときは、理由にかかわらず同じ文を出す", async () => {
  const page = await openLogin();
  for (const message of ["理由1", "理由2"]) {
    page.set("POST /api/login", s.error(401, "E-8", message));
    await send(page);
    assert.strictEqual(page.shown("message"), "ログインできません。");
    assertStays(page);
  }
});

test("S-1: 入力が正しくない欄の近くに文を出し、次の送信で消す", async () => {
  const page = await openLogin();
  const cases = [["loginName"], ["password"], ["loginName", "password"]];
  for (const fields of cases) {
    page.set("POST /api/login", s.reply(400, { code: "E-7", message: "m", fields: fields }));
    await send(page);
    for (const field of ["loginName", "password"]) {
      const wrong = fields.includes(field);
      assert.strictEqual(page.visible(field + "-error"), wrong, fields.join());
      assert.strictEqual(page.byId(field).getAttribute("aria-invalid"), wrong ? "true" : null, fields.join());
    }
    assert.strictEqual(page.visible("message"), false);
    assertStays(page);
  }
  assert.strictEqual(page.text("loginName-error"), "ログインの名前を、100文字までで入力してください。");
  assert.strictEqual(page.text("password-error"), "パスワードを、128文字までで入力してください。");

  page.set("POST /api/login", s.error(401, "E-8"));
  await send(page);
  assert.strictEqual(page.visible("loginName-error"), false);
  assert.strictEqual(page.visible("password-error"), false);
  assert.strictEqual(page.byId("password").hasAttribute("aria-invalid"), false);
});

test("S-1: E-7 に出せる欄がなければ、送信できなかった文を出す", async () => {
  const page = await openLogin();
  for (const fields of [[], ["amount"], "loginName", undefined]) {
    page.set("POST /api/login", s.reply(400, { code: "E-7", message: "m", fields: fields }));
    await send(page);
    assert.strictEqual(page.shown("message"), s.TEXT.unknown, String(fields));
    assertStays(page);
  }
});

test("S-1: E-1 は、自分の情報を確かめずに合言葉を受け取り直し、自動では送り直さない", async () => {
  const page = await openLogin({ "POST /api/login": s.error(403, "E-1") });
  page.set("GET /api/csrf-token", s.csrfReply("token-2"));

  await send(page);

  assert.strictEqual(page.shown("message"), "もう一度ログインしてください。");
  assert.deepStrictEqual(page.keys(), ["GET /api/csrf-token", "POST /api/login", "GET /api/csrf-token"]);
  assertStays(page);

  page.set("POST /api/login", s.reply(200, { displayName: "a", roles: ["APPLICANT"] }));
  await send(page);
  assert.strictEqual(page.sent("POST /api/login")[1].headers["X-CSRF-TOKEN"], "token-2");
  assert.deepStrictEqual(page.moves, ["assign /s2-my-applications.html"]);
});

test("S-1: E-1 のあとに合言葉を受け取れなければ、送信できなかった文を出す", async () => {
  const page = await openLogin({ "POST /api/login": s.error(403, "E-1") });
  page.set("GET /api/csrf-token", s.networkFailure());

  await send(page);

  assert.strictEqual(page.shown("message"), s.TEXT.unknown);
  assertStays(page);
});

test("S-1: 大きすぎる入力(E-9)は、短くするように案内し、打ち込んだ値を残す", async () => {
  const page = await openLogin({ "POST /api/login": s.error(413, "E-9", s.TEXT.tooLong) });

  await send(page);

  assert.strictEqual(page.shown("message"), s.TEXT.tooLong);
  assertStays(page);
});

test("S-1: サーバーのエラー、通信の失敗、読めない応答は、決まった文を出して画面に残る", async () => {
  const cases = [
    { answer: s.reply(500, { inquiryId: "q-1" }), sentence: s.TEXT.server + "q-1" },
    { answer: s.reply(500, { inquiryId: 1 }), sentence: s.TEXT.unknown },
    { answer: s.networkFailure(), sentence: s.TEXT.unknown },
    { answer: s.unreadableBody(200), sentence: s.TEXT.unknown },
    { answer: s.raw(200, "x"), sentence: s.TEXT.unknown },
    { answer: s.reply(200, {}), sentence: s.TEXT.unknown },
    { answer: s.reply(200, { displayName: "a", roles: [] }), sentence: s.TEXT.unknown },
    { answer: s.reply(200, { displayName: "a", roles: ["constructor"] }), sentence: s.TEXT.unknown },
    { answer: s.reply(413, { code: "E-9" }), sentence: s.TEXT.unknown },
    { answer: s.raw(415, ""), sentence: s.TEXT.unknown }
  ];
  const page = await openLogin();
  for (const target of cases) {
    page.set("POST /api/login", target.answer);
    await send(page);
    assert.strictEqual(page.shown("message"), target.sentence, JSON.stringify(target.answer));
    assertStays(page);
  }
});
