/*
 * 役割: S-5 申請の詳細の画面の動き(開いたとき、承認と却下、失敗の表示)を確かめる。
 * 存在理由: 見える申請だけを表示し、自分の申請には承認と却下を出さず、確かめの表示を挟んで送ることを
 * 確かめるため。共通の動き(ログアウトなど)は common.test.js にある。
 */
"use strict";

const test = require("node:test");
const assert = require("node:assert");
const s = require("./support/screen.js");

const APPLICANT = ["APPLICANT"];
const APPROVER = ["APPROVER"];
const BOTH = ["APPLICANT", "APPROVER"];

const DETAIL = "GET /api/applications/3";
const MINE = "GET /api/applications/mine";
const APPROVE = "POST /api/applications/3/approve";
const REJECT = "POST /api/applications/3/reject";

function openDetail(roles, changes = {}, options = {}) {
  return s.open("S-5", Object.assign({ search: "?id=3", routes: s.routes(roles, Object.assign({
    [APPROVE]: s.reply(200, { id: 3, status: "APPROVED" }),
    [REJECT]: s.reply(200, { id: 3, status: "REJECTED" })
  }, changes)) }, options));
}

async function openedDetail(roles, changes, options) {
  const page = openDetail(roles, changes, options);
  await s.settle();
  return page;
}

/* 詳細の表の、出ている欄の文字 */
function fields(page) {
  return Array.from(page.document.querySelectorAll("#detail td[data-field]"))
    .filter(page.visible).map((cell) => cell.textContent);
}

/* 「指定された申請はありません」の表示。中身と操作がなく、上部は同じ */
function assertNotFound(page, links, label) {
  assert.strictEqual(page.visible("not-found"), true, label);
  assert.strictEqual(page.document.querySelector("#not-found p").textContent, s.TEXT.notFound, label);
  assert.deepStrictEqual(Array.from(page.document.querySelectorAll("#not-found a"))
    .filter(page.visible).map((link) => link.textContent), links, label);
  assert.strictEqual(page.visible("detail"), false, label);
  assert.strictEqual(page.visible("actions"), false, label);
  assert.strictEqual(page.visible("load-error"), false, label);
  // 上部は、ほかの画面と同じ並びで、役割で使える一覧が出る
  const nav = links.map((link) => link.replace("に戻る", ""));
  assert.deepStrictEqual(page.header(), ["ホーム"].concat(nav, "ログアウト"), label);
}

/* 操作のボタンを押して、確かめの表示で決める */
async function decide(page, action) {
  await page.click(page.button(action + "-form"));
  await page.click("confirm-ok");
}

test("S-5: 申請者の役割がある人は、役割が分かってから自分の一覧を呼び、合言葉と詳細の応答は待たない", async () => {
  const csrf = s.hold();
  const me = s.hold();
  const detail = s.hold();
  const page = openDetail(BOTH, { "GET /api/csrf-token": csrf.promise, "GET /api/me": me.promise,
    [DETAIL]: detail.promise });
  await s.settle();
  assert.deepStrictEqual(page.keys(), ["GET /api/csrf-token", "GET /api/me", DETAIL]);

  me.resolve(s.user(BOTH));
  await s.settle();
  assert.deepStrictEqual(page.keys(), ["GET /api/csrf-token", "GET /api/me", DETAIL, MINE]);
  assert.strictEqual(page.visible("content"), false);

  csrf.resolve(s.csrfReply());
  detail.resolve(s.reply(200, s.item(3)));
  await s.settle();
  assert.strictEqual(page.visible("detail"), true);
});

test("S-5: 承認者だけの人には、自分の一覧を呼ばない", async () => {
  const page = await openedDetail(APPROVER);

  assert.deepStrictEqual(page.keys(), ["GET /api/csrf-token", "GET /api/me", DETAIL]);
});

test("S-5: 承認者が他人の申請を開くと、中身と、承認と却下の操作と、申請中の一覧への戻りを出す", async () => {
  for (const roles of [APPROVER, BOTH]) {
    const page = await openedDetail(roles, { [MINE]: s.reply(200, [s.item(4)]) });

    assert.deepStrictEqual(fields(page), ["3", "鈴木", "100円", "電車", "申請中"]);
    assert.strictEqual(page.visible("actions"), true);
    assert.strictEqual(page.visible("back-pending"), true);
    assert.strictEqual(page.visible("back-mine"), false);
    assert.strictEqual(page.visible("confirm"), false);
    // 取り消しと直しの操作はない
    assert.deepStrictEqual(page.controls(),
      [page.button("logout-form"), page.button("approve-form"), page.button("reject-form")]);
  }
});

test("S-5: 自分の申請かは一覧の番号で見分け、承認と却下を出さず、扱った承認者と日時と自分の一覧への戻りを出す", async () => {
  for (const roles of [APPLICANT, BOTH]) {
    const page = await openedDetail(roles, { [MINE]: s.reply(200, [s.item(3)]) });

    assert.deepStrictEqual(fields(page), ["3", "鈴木", "100円", "電車", "申請中", "", ""]);
    assert.strictEqual(page.visible("actions"), false);
    assert.strictEqual(page.visible("back-mine"), true);
    assert.strictEqual(page.visible("back-pending"), false);
    // 取り消しと直しの操作はない
    assert.deepStrictEqual(page.controls(), [page.button("logout-form")]);
  }
  const handled = s.item(3, { status: "APPROVED", handledByName: "佐藤", handledAt: "2026-12-27T15:30:00Z" });
  const page = await openedDetail(APPLICANT, { [MINE]: s.reply(200, [handled]), [DETAIL]: s.reply(200, handled) });
  assert.deepStrictEqual(fields(page), ["3", "鈴木", "100円", "電車", "承認済み", "佐藤", "2026-12-28 00:30"]);
  assert.strictEqual(page.visible("actions"), false);
});

test("S-5: 自分の一覧にない申請でも、承認者の役割がないか、申請中でなければ、承認と却下を出さない", async () => {
  const applicant = await openedDetail(APPLICANT);
  assert.strictEqual(applicant.visible("actions"), false);

  const approved = await openedDetail(APPROVER,
    { [DETAIL]: s.reply(200, s.item(3, { status: "APPROVED" })) });
  assert.strictEqual(approved.visible("actions"), false);
});

test("S-5: 申請者の名前と内容は、詳細でも確かめの表示でも、文字のまま出す", async () => {
  const content = "<script>alert(1)</script><img src=x onerror=alert(2)>";
  const page = await openedDetail(APPROVER,
    { [DETAIL]: s.reply(200, s.item(3, { applicantName: "<b>x</b>", content: content })) });
  await page.click(page.button("approve-form"));

  assert.deepStrictEqual(fields(page).slice(1, 4), ["<b>x</b>", "100円", content]);
  assert.strictEqual(page.text("confirm-applicant"), "<b>x</b>");
  assert.strictEqual(page.text("confirm-content"), content);
  assert.strictEqual(page.document.querySelector("main script, main img, main b"), null);
});

test("S-5: 番号の指定がないか数字だけでないときは、詳細と自分の一覧を呼ばずに「ない」を出す", async () => {
  const searches = ["", "?id=", "?id=abc", "?id=1e3", "?id=-1", "?id=1.5", "?id=%203", "?id=3%20", "?id=３",
    "?id=3%2F..", "?other=3"];
  for (const search of searches) {
    const page = await openedDetail(BOTH, {}, { search: search });
    assert.deepStrictEqual(page.keys(), ["GET /api/csrf-token", "GET /api/me"], search);
    assertNotFound(page, ["自分の申請の一覧に戻る", "申請中の申請の一覧に戻る"], search);
  }
});

test("S-5: 申請がないか見る権限がない(E-4)ときは「ない」を出し、戻り先は役割で決まる", async () => {
  const cases = [
    { roles: APPLICANT, links: ["自分の申請の一覧に戻る"] },
    { roles: APPROVER, links: ["申請中の申請の一覧に戻る"] },
    { roles: BOTH, links: ["自分の申請の一覧に戻る", "申請中の申請の一覧に戻る"] }
  ];
  for (const target of cases) {
    const page = await openedDetail(target.roles, { [DETAIL]: s.error(404, "E-4") });
    assertNotFound(page, target.links, target.roles.join());
    assert.strictEqual(page.shown("load-error"), null);
  }
});

test("S-5: 申請者の役割がある人は、「ない」を出す前に自分の一覧の結果を見る", async () => {
  const mine = s.hold();
  const page = await openedDetail(BOTH, { [DETAIL]: s.error(404, "E-4"), [MINE]: mine.promise });
  assert.strictEqual(page.visible("not-found"), false);
  assert.strictEqual(page.visible("content"), false);
  mine.resolve(s.reply(200, []));
  await s.settle();
  assert.strictEqual(page.visible("not-found"), true);

  const failed = await openedDetail(BOTH,
    { [DETAIL]: s.error(404, "E-4"), [MINE]: s.reply(500, { inquiryId: "q" }) });
  assert.strictEqual(failed.shown("load-error"), s.TEXT.loadFailed);
  assert.strictEqual(failed.visible("not-found"), false);
});

test("S-5: 詳細と自分の一覧の失敗は、詳細を先に扱う", async () => {
  const detail = s.hold();
  const page = await openedDetail(BOTH, { [DETAIL]: detail.promise, [MINE]: s.reply(500, { inquiryId: "q" }) });
  assert.strictEqual(page.visible("load-error"), false);
  detail.resolve(s.error(401, "E-2"));
  await s.settle();
  assert.deepStrictEqual(page.moves, ["replace /index.html"]);
  assert.strictEqual(page.visible("load-error"), false);

  // 詳細の失敗は、自分の一覧の応答を待たない。あとで失敗しても、受け取り手のない失敗にしない
  const mine = s.hold();
  const second = await openedDetail(BOTH, { [DETAIL]: s.networkFailure(), [MINE]: mine.promise });
  assert.strictEqual(second.shown("load-error"), s.TEXT.loadFailed);
  mine.resolve(s.networkFailure());
  await s.settle();
});

test("S-5: 自分の一覧の読み込みに失敗したら、詳細が読めても、読み込みの失敗の文だけを出す", async () => {
  const failures = [s.networkFailure(), s.reply(200, {}), s.reply(500, { inquiryId: "q" }),
    s.error(403, "E-3")];
  for (const failure of failures) {
    const page = await openedDetail(APPLICANT, { [MINE]: failure });
    assert.strictEqual(page.shown("load-error"), s.TEXT.loadFailed, JSON.stringify(failure));
    assert.strictEqual(page.visible("content"), false);
    assert.deepStrictEqual(page.header(), []);
    assert.deepStrictEqual(page.controls(), []);
  }
});

test("S-5: 詳細の応答の形が決まりと違えば、読み込みの失敗にする", async () => {
  const broken = [null, [], s.item(-1), s.item(3, { amount: "1" }), s.item(3, { content: null }),
    s.item(3, { applicantName: null }), s.item(3, { status: "DONE" }), s.item(3, { handledByName: 1 }),
    s.item(3, { handledAt: "x" })];
  for (const body of broken) {
    const page = await openedDetail(APPROVER, { [DETAIL]: s.reply(200, body) });
    assert.strictEqual(page.shown("load-error"), s.TEXT.loadFailed, JSON.stringify(body));
    assert.strictEqual(page.visible("content"), false);
    assert.deepStrictEqual(page.controls(), []);
  }
});

test("S-5: 承認と却下の前に、申請の中身を出して「やめる」が選ばれた確かめの表示を挟み、やめると送らない", async () => {
  const page = await openedDetail(APPROVER, { [DETAIL]: s.reply(200, s.item(3, { amount: 860 })) });
  const cases = [
    { action: "approve", title: "この申請を承認しますか。", ok: "承認する" },
    { action: "reject", title: "この申請を却下しますか。", ok: "却下する" }
  ];
  for (const target of cases) {
    await page.submit(target.action + "-form");

    assert.strictEqual(page.byId("confirm").open, true, target.action);
    assert.strictEqual(page.text("confirm-title"), target.title);
    assert.deepStrictEqual(["id", "applicant", "amount", "content"].map((name) => page.text("confirm-" + name)),
      ["3", "鈴木", "860円", "電車"]);
    assert.strictEqual(page.text("confirm-ok"), target.ok);
    assert.strictEqual(page.document.activeElement, page.byId("confirm-cancel"), target.action);

    await page.click("confirm-cancel");
    assert.strictEqual(page.byId("confirm").open, false, target.action);
  }
  assert.strictEqual(page.requests.filter((request) => request.method === "POST").length, 0);
});

test("S-5: 承認と却下は、合言葉を付けて送り、成功したら印を残して申請中の一覧に移る", async () => {
  const cases = [
    { action: "approve", key: APPROVE, flash: "approved:3" },
    { action: "reject", key: REJECT, flash: "rejected:3" }
  ];
  for (const target of cases) {
    const page = await openedDetail(APPROVER);

    await decide(page, target.action);

    const sent = page.sent(target.key);
    assert.strictEqual(sent.length, 1, target.action);
    assert.strictEqual(sent[0].headers["X-CSRF-TOKEN"], "token-1");
    assert.strictEqual(sent[0].body, undefined);
    assert.deepStrictEqual(page.moves, ["assign /s4-pending.html"]);
    assert.deepStrictEqual(page.storage(), { "expense.flash": target.flash });
    assert.strictEqual(page.byId("confirm").open, false);
  }
});

test("S-5: 送っている間は承認も却下も押せず、続けて決めても要求は1回", async () => {
  const held = s.hold();
  const page = await openedDetail(APPROVER, { [APPROVE]: held.promise });

  await decide(page, "approve");
  assert.strictEqual(page.button("approve-form").disabled, true);
  assert.strictEqual(page.button("reject-form").disabled, true);
  await page.click("confirm-ok");
  await page.submit("approve-form");
  await page.submit("reject-form");

  assert.strictEqual(page.byId("confirm").open, false);
  assert.strictEqual(page.requests.filter((request) => request.method === "POST").length, 1);
  held.resolve(s.reply(200, { id: 3, status: "APPROVED" }));
  await s.settle();
  assert.deepStrictEqual(page.moves, ["assign /s4-pending.html"]);
});

test("S-5: 開いている間に扱われて E-4 になったら、中身と操作を消して「ない」を出し、上部は残す", async () => {
  for (const [action, key] of [["approve", APPROVE], ["reject", REJECT]]) {
    const page = await openedDetail(APPROVER, { [key]: s.error(404, "E-4") });

    await decide(page, action);

    assertNotFound(page, ["申請中の申請の一覧に戻る"], action);
    assert.deepStrictEqual(page.header(), ["ホーム", "申請中の申請の一覧", "ログアウト"]);
    assert.deepStrictEqual(page.moves, []);
  }
});

test("S-5: E-5 と E-6 は、サーバーの文を出して、承認と却下の操作を消す", async () => {
  const cases = [s.error(409, "E-5", s.TEXT.notPending), s.error(403, "E-6", s.TEXT.ownApplication)];
  for (const answer of cases) {
    for (const [action, key] of [["approve", APPROVE], ["reject", REJECT]]) {
      const page = await openedDetail(APPROVER, { [key]: answer });

      await decide(page, action);

      assert.strictEqual(page.shown("message"), JSON.parse(answer.text).message, action);
      assert.strictEqual(page.visible("actions"), false, action);
      assert.strictEqual(page.visible("detail"), true, action);
      assert.deepStrictEqual(page.header(), ["ホーム", "申請中の申請の一覧", "ログアウト"]);
      assert.deepStrictEqual(page.moves, []);
    }
  }
});

test("S-5: 承認と却下を送れなかったときは決まった文を出し、画面に残って、もう一度押せる", async () => {
  const unknown = s.TEXT.unknown + s.TEXT.checkList;
  const cases = [
    { answer: s.error(403, "E-3", "その操作はできません。"), sentence: "その操作はできません。" },
    { answer: s.error(413, "E-9", s.TEXT.tooLong), sentence: s.TEXT.tooLong },
    { answer: s.reply(500, { inquiryId: "q-3" }), sentence: s.TEXT.server + "q-3" },
    { answer: s.networkFailure(), sentence: unknown },
    { answer: s.unreadableBody(200), sentence: unknown },
    { answer: s.raw(200, "x"), sentence: unknown },
    { answer: s.reply(200, {}), sentence: unknown },
    { answer: s.reply(409, { code: "E-5" }), sentence: unknown },
    { answer: s.reply(403, { code: "E-6" }), sentence: unknown }
  ];
  for (const [action, key, other] of [["approve", APPROVE, "REJECTED"], ["reject", REJECT, "APPROVED"]]) {
    const page = await openedDetail(APPROVER);
    // 反対の結果が返ったときも、できたことにしない
    for (const target of cases.concat({ answer: s.reply(200, { id: 3, status: other }), sentence: unknown })) {
      page.set(key, target.answer);
      await decide(page, action);
      assert.strictEqual(page.shown("message"), target.sentence, action + JSON.stringify(target.answer));
      assert.strictEqual(page.visible("actions"), true);
      assert.strictEqual(page.button("approve-form").disabled, false);
      assert.strictEqual(page.button("reject-form").disabled, false);
      assert.deepStrictEqual(page.header(), ["ホーム", "申請中の申請の一覧", "ログアウト"]);
      assert.deepStrictEqual(page.moves, []);
      assert.deepStrictEqual(page.storage(), {});
    }
  }
});

test("S-5: 承認と却下の E-2 は S-1 に移り、E-1 は合言葉を受け取り直して送り直しを促す", async () => {
  for (const [action, key] of [["approve", APPROVE], ["reject", REJECT]]) {
    const expired = await openedDetail(APPROVER, { [key]: s.error(401, "E-2") });
    await decide(expired, action);
    assert.deepStrictEqual(expired.moves, ["replace /index.html"], action);

    const forged = await openedDetail(APPROVER, { [key]: s.error(403, "E-1") });
    forged.set("GET /api/csrf-token", s.csrfReply("token-2"));
    await decide(forged, action);
    assert.strictEqual(forged.shown("message"), s.TEXT.sendAgain, action);
    assert.strictEqual(forged.sent(key).length, 1, action);
    assert.strictEqual(forged.visible("actions"), true, action);
  }
});
