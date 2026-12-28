/*
 * 役割: ログインのあとの画面(S-2〜S-5)に共通の動きを確かめる(開いたときの読み込み、上部のリンク、
 * ログインの状態と役割、読み込みの失敗、操作の結果の表示、ログアウト、E-1、「戻る」)。
 * 存在理由: 画面一覧と処理の設計書の「画面に共通の決まり」が、どの画面でも同じに守られることを確かめるため。
 */
"use strict";

const test = require("node:test");
const assert = require("node:assert");
const s = require("./support/screen.js");

const APPLICANT = ["APPLICANT"];
const APPROVER = ["APPROVER"];
const BOTH = ["APPLICANT", "APPROVER"];

/* 画面ごとの、開くための条件。roles は中身が出る役割、content は中身の読み込みの要求 */
const SCREENS = [
  { id: "S-2", roles: APPLICANT, content: "GET /api/applications/mine", search: "" },
  { id: "S-3", roles: APPLICANT, content: null, search: "" },
  { id: "S-4", roles: APPROVER, content: "GET /api/applications/pending", search: "" },
  { id: "S-5", roles: APPROVER, content: "GET /api/applications/3", search: "?id=3" }
];

const LINKS = {
  APPLICANT: ["ホーム", "自分の申請の一覧", "ログアウト"],
  APPROVER: ["ホーム", "申請中の申請の一覧", "ログアウト"],
  BOTH: ["ホーム", "自分の申請の一覧", "申請中の申請の一覧", "ログアウト"]
};

function openScreen(screen, changes = {}, options = {}) {
  return s.open(screen.id, Object.assign({ search: screen.search,
    routes: s.routes(screen.roles, changes) }, options));
}

async function openedScreen(screen, changes, options) {
  const page = openScreen(screen, changes, options);
  await s.settle();
  return page;
}

/* 開いたときの読み込みで起こす失敗 */
function loadFailures() {
  return [s.networkFailure(), s.unreadableBody(200), s.reply(500, { inquiryId: "q" }),
    s.raw(200, "<html>"), s.reply(200, {}), s.raw(418, "")];
}

/* 読み込みに失敗した画面は、決まった文だけを出し、上部のリンクも操作も出さず、何も送らない */
function assertLoadFailed(page, label) {
  assert.strictEqual(page.shown("load-error"), s.TEXT.loadFailed, label);
  assert.deepStrictEqual(page.header(), [], label);
  assert.deepStrictEqual(page.controls(), [], label);
  assert.strictEqual(page.visible("user-info"), false, label);
  assert.strictEqual(page.visible("content"), false, label);
  assert.strictEqual(page.visible("not-allowed"), false, label);
  assert.deepStrictEqual(page.moves, [], label);
  assert.deepStrictEqual(page.requests.filter((request) => request.method !== "GET"), [], label);
}

test("S-2〜S-5: 開いたときは、合言葉、自分の情報、一覧や詳細を、互いの応答を待たずに送る", async () => {
  for (const screen of SCREENS) {
    const held = {};
    const answers = s.routes(screen.roles);
    const keys = ["GET /api/csrf-token", "GET /api/me"].concat(screen.content === null ? [] : [screen.content]);
    const changes = {};
    keys.forEach((key) => {
      held[key] = s.hold();
      changes[key] = held[key].promise;
    });
    const page = await openedScreen(screen, changes);

    assert.deepStrictEqual(page.keys(), keys, screen.id);
    assert.strictEqual(page.visible("content"), false, screen.id);
    assert.deepStrictEqual(page.header(), [], screen.id);
    assert.deepStrictEqual(page.controls(), [], screen.id);

    // 1つでも応答がそろわないうちは、中身と操作を出さない
    for (const key of keys) {
      assert.strictEqual(page.visible("content"), false, screen.id + " " + key);
      held[key].resolve(answers[key]);
      await s.settle();
    }
    assert.strictEqual(page.visible("content"), true, screen.id);
    assert.strictEqual(page.visible("load-error"), false, screen.id);
  }
});

test("S-1〜S-5: 入力の欄と送信のボタンは、画面のプログラムが動き出すまで出ない", async () => {
  for (const screen of Object.keys(s.PAGES)) {
    const none = await s.opened(screen, { routes: {}, scripts: () => false });
    assert.deepStrictEqual(none.controls(), [], screen);
    assert.deepStrictEqual(none.header(), [], screen);
    assert.strictEqual(none.document.querySelector("noscript").textContent.includes(
      "この画面を使うには、JavaScript を有効にしてください。"), true, screen);

    // 画面ごとのプログラムだけが読み込めなかったときも、出ない
    const commonOnly = await s.opened(screen, { routes: {}, scripts: (source) => source === "/js/common.js" });
    assert.deepStrictEqual(commonOnly.controls(), [], screen);
    assert.deepStrictEqual(commonOnly.requests, [], screen);
  }
});

test("S-2〜S-5: ログインしていないときは、S-1 に移り、中身を出さない", async () => {
  for (const screen of SCREENS) {
    const changes = { "GET /api/me": s.error(401, "E-2") };
    if (screen.content !== null) {
      changes[screen.content] = s.error(401, "E-2");
    }
    const page = await openedScreen(screen, changes);

    assert.deepStrictEqual(page.moves, ["replace /index.html"], screen.id);
    assert.strictEqual(page.visible("content"), false, screen.id);
    assert.strictEqual(page.visible("load-error"), false, screen.id);
    assert.deepStrictEqual(page.header(), [], screen.id);
  }
});

test("S-2〜S-5: 失敗と決まったら残りの応答を待たず、あとで失敗しても受け取り手のない失敗にしない", async () => {
  for (const screen of SCREENS) {
    const contentKeys = screen.content === null ? [] : [screen.content];
    const cases = [
      { failing: "GET /api/csrf-token", answer: s.networkFailure(), waiting: ["GET /api/me"].concat(contentKeys) },
      { failing: "GET /api/me", answer: s.error(401, "E-2"), waiting: contentKeys },
      { failing: "GET /api/me", answer: s.reply(500, { inquiryId: "q" }), waiting: contentKeys }
    ];
    for (const target of cases) {
      const held = target.waiting.map(() => s.hold());
      const changes = { [target.failing]: target.answer };
      target.waiting.forEach((key, index) => {
        changes[key] = held[index].promise;
      });
      const page = await openedScreen(screen, changes);

      const moved = page.moves.length > 0;
      assert.strictEqual(moved || page.shown("load-error") === s.TEXT.loadFailed, true,
        screen.id + " " + target.failing);
      // あとから届く失敗。受け取り手がないと、このファイルの後始末の確かめで失敗する
      held.forEach((waiting) => waiting.resolve(s.networkFailure()));
      await s.settle();
      assert.strictEqual(page.visible("content"), false, screen.id);
    }
  }
});

test("S-2〜S-5: 合言葉、自分の情報、一覧や詳細の順に確かめる", async () => {
  for (const screen of SCREENS) {
    // 合言葉の失敗は、自分の情報がログインしていないという応答より先に扱う
    const first = await openedScreen(screen,
      { "GET /api/csrf-token": s.networkFailure(), "GET /api/me": s.error(401, "E-2") });
    assertLoadFailed(first, screen.id);

    if (screen.content === null) {
      continue;
    }
    // 一覧や詳細が先に失敗しても、自分の情報の結果を見てから扱う
    const me = s.hold();
    const second = await openedScreen(screen,
      { "GET /api/me": me.promise, [screen.content]: s.reply(500, { inquiryId: "q" }) });
    assert.strictEqual(second.visible("load-error"), false, screen.id);
    assert.deepStrictEqual(second.moves, [], screen.id);
    me.resolve(s.error(401, "E-2"));
    await s.settle();
    assert.deepStrictEqual(second.moves, ["replace /index.html"], screen.id);
    assert.strictEqual(second.visible("load-error"), false, screen.id);
  }
});

test("S-2〜S-4: 役割が足りないときは、一覧の応答を待たずに、使えない表示と使える画面へのリンクを出す", async () => {
  const cases = [
    { screen: SCREENS[0], roles: APPROVER, links: ["申請中の申請の一覧へ"], header: LINKS.APPROVER },
    { screen: SCREENS[1], roles: APPROVER, links: ["申請中の申請の一覧へ"], header: LINKS.APPROVER },
    { screen: SCREENS[2], roles: APPLICANT, links: ["自分の申請の一覧へ"], header: LINKS.APPLICANT }
  ];
  for (const target of cases) {
    const content = s.hold();
    const changes = { "GET /api/me": s.user(target.roles) };
    if (target.screen.content !== null) {
      changes[target.screen.content] = content.promise;
    }
    const page = await openedScreen(target.screen, changes);
    const check = () => {
      assert.strictEqual(page.visible("not-allowed"), true, target.screen.id);
      assert.strictEqual(page.document.querySelector("#not-allowed p").textContent, s.TEXT.notAllowed);
      assert.deepStrictEqual(Array.from(page.document.querySelectorAll("#not-allowed a"))
        .filter(page.visible).map((link) => link.textContent), target.links, target.screen.id);
      assert.deepStrictEqual(page.header(), target.header, target.screen.id);
      assert.strictEqual(page.visible("content"), false, target.screen.id);
      assert.strictEqual(page.visible("load-error"), false, target.screen.id);
      assert.strictEqual(page.controls().length, 1, target.screen.id); // ログアウトだけ
    };
    check();
    // あとで一覧の応答が届いても変わらない
    content.resolve(s.error(403, "E-3"));
    await s.settle();
    check();
  }
});

test("S-2〜S-5: 開いたときの読み込みに失敗したら、読み込みの失敗の文だけを出す", async () => {
  for (const screen of SCREENS) {
    const keys = ["GET /api/csrf-token", "GET /api/me"].concat(screen.content === null ? [] : [screen.content]);
    for (const key of keys) {
      for (const failure of loadFailures()) {
        const page = await openedScreen(screen, { [key]: failure });
        assertLoadFailed(page, screen.id + " " + key + " " + JSON.stringify(failure));
      }
    }
  }
});

test("S-2〜S-5: 合言葉の応答の形が決まりと違えば、読み込みの失敗にする", async () => {
  const broken = [null, [], { token: "", headerName: "X-CSRF-TOKEN" }, { token: "t", headerName: "" },
    { token: 1, headerName: "X-CSRF-TOKEN" }, { token: "t" }];
  for (const screen of SCREENS) {
    for (const body of broken) {
      const page = await openedScreen(screen, { "GET /api/csrf-token": s.reply(200, body) });
      assertLoadFailed(page, screen.id + " " + JSON.stringify(body));
    }
  }
});

test("S-2〜S-5: 自分の情報の応答の形が決まりと違えば、読み込みの失敗にする", async () => {
  const broken = [null, { roles: ["APPLICANT"] }, { displayName: null, roles: ["APPLICANT"] },
    { displayName: "a", roles: "APPLICANT" }, { displayName: "a", roles: ["ADMIN"] },
    { displayName: "a", roles: ["constructor"] }, { displayName: "a", roles: [null] }];
  for (const screen of SCREENS) {
    for (const body of broken) {
      const page = await openedScreen(screen, { "GET /api/me": s.reply(200, body) });
      assertLoadFailed(page, screen.id + " " + JSON.stringify(body));
    }
  }
});

test("S-2〜S-5: 上部は、表示の名前と役割、ホーム、役割で使える一覧、ログアウトの順に出る", async () => {
  const cases = [
    { roles: APPLICANT, names: "申請者", links: LINKS.APPLICANT, home: "/s2-my-applications.html",
      screens: ["S-2", "S-3", "S-5"] },
    { roles: APPROVER, names: "承認者", links: LINKS.APPROVER, home: "/s4-pending.html",
      screens: ["S-4", "S-5"] },
    { roles: BOTH, names: "申請者・承認者", links: LINKS.BOTH, home: "/s2-my-applications.html",
      screens: ["S-2", "S-3", "S-4", "S-5"] }
  ];
  for (const target of cases) {
    for (const screen of SCREENS.filter((one) => target.screens.includes(one.id))) {
      const page = await openedScreen(screen, { "GET /api/me": s.user(target.roles) });
      const label = screen.id + " " + target.names;
      assert.strictEqual(page.shown("user-info"), "ログイン中: 山田（" + target.names + "）", label);
      assert.deepStrictEqual(page.header(), target.links, label);
      assert.strictEqual(page.byId("nav-home").getAttribute("href"), target.home, label);
      assert.deepStrictEqual(Array.from(page.document.querySelectorAll("#nav [data-role] a"),
        (link) => link.getAttribute("href")), ["/s2-my-applications.html", "/s4-pending.html"], label);
    }
  }
});

test("S-2〜S-5: 表示の名前に画面の部品に見える文字があっても、文字のまま出す", async () => {
  const name = "<img src=x onerror=alert(1)><b>x</b>";
  for (const screen of SCREENS) {
    const page = await openedScreen(screen, { "GET /api/me": s.user(screen.roles, name) });
    assert.strictEqual(page.text("displayName"), name, screen.id);
    assert.strictEqual(page.document.querySelector("header b, header img"), null, screen.id);
  }
});

test("S-2〜S-5: 操作の結果の印は、API を呼ぶ前に読んで消し、読み込めたら1回だけ出す", async () => {
  const cases = [
    { flash: "applied:7", sentence: "申請しました。申請の番号は 7 です。" },
    { flash: "approved:8", sentence: "申請の番号 8 を承認しました。" },
    { flash: "rejected:9", sentence: "申請の番号 9 を却下しました。" }
  ];
  for (const screen of SCREENS) {
    for (const target of cases) {
      const csrf = s.hold();
      const page = await openedScreen(screen, { "GET /api/csrf-token": csrf.promise }, { flash: target.flash });
      // 応答が届く前に、保存場所からは消えている
      assert.deepStrictEqual(page.storage(), {}, screen.id);
      csrf.resolve(s.csrfReply());
      await s.settle();
      assert.strictEqual(page.shown("notice"), target.sentence, screen.id);
      // 結果を出している画面でも、上部は同じで、「ホーム」の行き先がある
      const applicant = screen.roles === APPLICANT;
      assert.deepStrictEqual(page.header(), applicant ? LINKS.APPLICANT : LINKS.APPROVER, screen.id);
      assert.strictEqual(page.byId("nav-home").getAttribute("href"),
        applicant ? "/s2-my-applications.html" : "/s4-pending.html", screen.id);
    }
    const again = await openedScreen(screen);
    assert.strictEqual(again.visible("notice"), false, screen.id);
  }
});

test("S-2〜S-5: 決まった形でない印は、結果の文を出さずに消す", async () => {
  const values = ["applied:abc", "applied:", "deleted:1", "constructor:1", "applied:1:2", "applied:1<b>",
    " applied:1", "applied:-1", "applied:1\n", "{}", ""];
  for (const screen of SCREENS) {
    for (const value of values) {
      const page = await openedScreen(screen, {}, { flash: value });
      assert.strictEqual(page.visible("notice"), false, screen.id + " " + value);
      assert.deepStrictEqual(page.storage(), {}, screen.id + " " + value);
      assert.strictEqual(page.visible("content"), true, screen.id);
    }
  }
});

test("S-2〜S-5: 読み込みに失敗しても、ログインの画面に移っても、印は残らない", async () => {
  for (const screen of SCREENS) {
    for (const answer of [s.networkFailure(), s.error(401, "E-2")]) {
      const page = await openedScreen(screen, { "GET /api/me": answer }, { flash: "applied:7" });
      assert.deepStrictEqual(page.storage(), {}, screen.id);
      assert.strictEqual(page.visible("notice"), false, screen.id);
    }
  }
});

test("S-2〜S-5: 保存場所が使えないときも、画面が開き、ログアウトで移れる", async () => {
  const unusable = [
    () => {
      throw new Error("denied");
    },
    () => ({
      getItem: () => {
        throw new Error("denied");
      },
      removeItem: () => {
        throw new Error("denied");
      }
    })
  ];
  for (const screen of SCREENS) {
    for (const storage of unusable) {
      const page = await openedScreen(screen, {}, { storage: storage });
      assert.strictEqual(page.visible("content"), true, screen.id);
      assert.strictEqual(page.visible("notice"), false, screen.id);
      await page.submit("logout-form");
      assert.deepStrictEqual(page.moves, ["assign /index.html"], screen.id);
    }
  }
});

test("S-2〜S-5: ログアウトは、合言葉をヘッダーに付けて送り、成功したら印を消して S-1 に移る", async () => {
  for (const screen of SCREENS) {
    const page = await openedScreen(screen);
    page.window.sessionStorage.setItem("expense.flash", "applied:1");

    await page.click(page.button("logout-form"));

    const sent = page.sent("POST /api/logout");
    assert.strictEqual(sent.length, 1, screen.id);
    assert.strictEqual(sent[0].headers["X-CSRF-TOKEN"], "token-1", screen.id);
    assert.strictEqual(sent[0].body, undefined, screen.id);
    assert.deepStrictEqual(page.moves, ["assign /index.html"], screen.id);
    assert.deepStrictEqual(page.storage(), {}, screen.id);
  }
});

test("S-2〜S-5: 合言葉は読む要求に付けず、URL にも保存場所にも置かない", async () => {
  for (const screen of SCREENS) {
    const page = await openedScreen(screen);
    await page.click(page.button("logout-form"));

    for (const request of page.requests) {
      assert.strictEqual(request.url.includes("token-1"), false, screen.id);
      if (request.method === "GET") {
        assert.strictEqual(request.headers["X-CSRF-TOKEN"], undefined, screen.id);
      }
    }
    assert.strictEqual(page.moves.join().includes("token-1"), false, screen.id);
    assert.deepStrictEqual(page.storage(), {}, screen.id);
  }
});

test("S-2〜S-5: ログアウトを続けて押しても、要求は1回", async () => {
  for (const screen of SCREENS) {
    const held = s.hold();
    const page = await openedScreen(screen, { "POST /api/logout": held.promise });

    await page.click(page.button("logout-form"));
    assert.strictEqual(page.button("logout-form").disabled, true, screen.id);
    await page.click(page.button("logout-form"));
    // ボタンを通さずに送信の出来事が起きても、送らない
    await page.submit("logout-form");

    assert.strictEqual(page.sent("POST /api/logout").length, 1, screen.id);
    held.resolve(s.raw(204, ""));
    await s.settle();
    assert.deepStrictEqual(page.moves, ["assign /index.html"], screen.id);
  }
});

test("S-2〜S-5: ログアウトに失敗したら画面に残り、上部はそのままで、もう一度押せる", async () => {
  const cases = [
    { answer: s.networkFailure(), sentence: s.TEXT.unknown },
    { answer: s.unreadableBody(204), sentence: s.TEXT.unknown },
    { answer: s.reply(500, { inquiryId: "q-9" }), sentence: s.TEXT.server + "q-9" },
    { answer: s.reply(500, {}), sentence: s.TEXT.unknown },
    { answer: s.raw(500, "<html>"), sentence: s.TEXT.unknown },
    { answer: s.reply(200, {}), sentence: s.TEXT.unknown },
    { answer: s.raw(418, ""), sentence: s.TEXT.unknown }
  ];
  for (const screen of SCREENS) {
    const page = await openedScreen(screen);
    const header = page.header();
    for (const target of cases) {
      page.set("POST /api/logout", target.answer);
      await page.click(page.button("logout-form"));
      assert.strictEqual(page.shown("message"), target.sentence, screen.id);
      assert.strictEqual(page.button("logout-form").disabled, false, screen.id);
      assert.deepStrictEqual(page.header(), header, screen.id);
      assert.strictEqual(page.visible("content"), true, screen.id);
      assert.deepStrictEqual(page.moves, [], screen.id);
    }
    page.set("POST /api/logout", s.error(401, "E-2"));
    await page.click(page.button("logout-form"));
    assert.deepStrictEqual(page.moves, ["replace /index.html"], screen.id);
  }
});

test("S-2〜S-5: 送信の E-1 は、API-3 で確かめて合言葉を受け取り直し、自動では送り直さない", async () => {
  for (const screen of SCREENS) {
    const page = await openedScreen(screen, { "POST /api/logout": s.error(403, "E-1") });
    const header = page.header();
    page.set("GET /api/csrf-token", s.csrfReply("token-2"));

    await page.click(page.button("logout-form"));

    assert.strictEqual(page.sent("POST /api/logout").length, 1, screen.id);
    assert.strictEqual(page.sent("GET /api/me").length, 2, screen.id);
    assert.strictEqual(page.sent("GET /api/csrf-token").length, 2, screen.id);
    assert.strictEqual(page.shown("message"), s.TEXT.sendAgain, screen.id);
    assert.deepStrictEqual(page.header(), header, screen.id);
    assert.deepStrictEqual(page.moves, [], screen.id);

    page.set("POST /api/logout", s.raw(204, ""));
    await page.click(page.button("logout-form"));
    assert.strictEqual(page.sent("POST /api/logout")[1].headers["X-CSRF-TOKEN"], "token-2", screen.id);
  }
});

test("S-2〜S-5: 送信の E-1 のあと、ログインの状態が消えていれば S-1 に移る", async () => {
  for (const screen of SCREENS) {
    const page = await openedScreen(screen, { "POST /api/logout": s.error(403, "E-1") });
    page.set("GET /api/me", s.error(401, "E-2"));

    await page.click(page.button("logout-form"));

    assert.deepStrictEqual(page.moves, ["replace /index.html"], screen.id);
    assert.strictEqual(page.sent("GET /api/csrf-token").length, 1, screen.id);
  }
});

test("S-2〜S-5: 送信の E-1 のあとの確かめに失敗したら、送信できなかった文を出して、もう一度押せる", async () => {
  const cases = [
    { key: "GET /api/me", answer: s.reply(500, { inquiryId: "q-4" }), sentence: s.TEXT.server + "q-4" },
    { key: "GET /api/me", answer: s.networkFailure(), sentence: s.TEXT.unknown },
    { key: "GET /api/csrf-token", answer: s.networkFailure(), sentence: s.TEXT.unknown }
  ];
  for (const screen of SCREENS) {
    for (const target of cases) {
      const page = await openedScreen(screen, { "POST /api/logout": s.error(403, "E-1") });
      page.set(target.key, target.answer);
      await page.click(page.button("logout-form"));
      assert.strictEqual(page.shown("message"), target.sentence, screen.id);
      assert.strictEqual(page.button("logout-form").disabled, false, screen.id);
      assert.deepStrictEqual(page.moves, [], screen.id);
    }
  }
});

test("S-1〜S-5: 「戻る」で画面が復元されたら、中身を隠して読み込み直す", async () => {
  const all = [{ id: "S-1", roles: [], search: "" }].concat(SCREENS);
  for (const screen of all) {
    const page = await openedScreen(screen);
    const show = (persisted) => page.window.dispatchEvent(
      new page.window.PageTransitionEvent("pageshow", { persisted: persisted }));

    show(false);
    assert.deepStrictEqual(page.moves, [], screen.id);
    assert.strictEqual(page.document.body.hidden, false, screen.id);
    show(true);
    assert.deepStrictEqual(page.moves, ["reload"], screen.id);
    assert.strictEqual(page.document.body.hidden, true, screen.id);
  }
});
