/*
 * 役割: 画面の単体のテストで共通に使う部品。本番の HTML を jsdom(画面の部品の動きをまねる道具)で読み、
 * HTML に書かれた script の並びのとおりに本番のプログラムを動かす。API の応答と画面の移動は、偽物にする。
 * 存在理由: 本番のファイルを変えずに、サーバーもブラウザーも使わないで、画面の動きを確かめるため。
 * 決まり:
 *   - 固定の長さの時間は待たない。応答の順番は、テストの側が約束(Promise)を手で解決して決める。
 *   - 受け取り手のない失敗、画面の部品の中の例外、用意していない要求があれば、そのテストを失敗にする。
 */
"use strict";

const assert = require("node:assert");
const fs = require("node:fs");
const path = require("node:path");
const vm = require("node:vm");
const { afterEach } = require("node:test");
const { JSDOM, VirtualConsole } = require("jsdom");

const STATIC_DIR = path.resolve(__dirname, "../../../../main/resources/static");

const PAGES = {
  "S-1": "index.html",
  "S-2": "s2-my-applications.html",
  "S-3": "s3-new-application.html",
  "S-4": "s4-pending.html",
  "S-5": "s5-detail.html"
};

/* 仕様と画面で決まった文 */
const TEXT = {
  loadFailed: "読み込みに失敗しました。読み込み直してください。",
  sendAgain: "送信できませんでした。もう一度操作してください。",
  unknown: "通信に失敗したか、応答を読めませんでした。",
  checkList: "できたかどうかを、一覧で確かめてください。",
  server: "エラーが起きました。問い合わせ番号: ",
  notFound: "指定された申請はありません。",
  notAllowed: "この画面は使えません。",
  // 次の3つは、API 仕様書の E-9、E-5、E-6 の文。サーバーが message で返すものを、そのまま出す
  tooLong: "入力が長すぎます。短くして、もう一度送ってください。",
  notPending: "この申請は申請中ではありません。",
  ownApplication: "自分の申請は承認も却下もできません。"
};

/* テストの中で起きた、あってはならないこと */
const problems = [];

process.on("unhandledRejection", (reason) => {
  problems.push("受け取り手のない失敗: " + ((reason && reason.stack) || JSON.stringify(reason)));
});

afterEach(async () => {
  await settle();
  const found = problems.splice(0);
  assert.deepStrictEqual(found, [], found.join("\n"));
});

// 偽の応答はすべて約束(Promise)なので、たまった続きの処理が終わるまで順番を譲れば、画面は落ち着く。
// 2回目は、受け取り手のない失敗の知らせが届いたあとまで進めるため
async function settle() {
  for (let i = 0; i < 2; i++) {
    await new Promise((resolve) => setImmediate(resolve));
  }
}

/* ---- API の偽の応答 ---- */

// 状態コードと本文(JSON にする)の応答
function reply(status, body) {
  return { status: status, text: body === undefined ? "" : JSON.stringify(body) };
}

// 本文を、そのままの文字で返す応答(読めない応答を作る)
function raw(status, text) {
  return { status: status, text: text };
}

// 通信の失敗
function networkFailure() {
  return { fail: true };
}

// 本文を読んでいる途中の失敗
function unreadableBody(status) {
  return { status: status, textFails: true };
}

// あとでテストの側が答える約束。resolve に、上の応答を渡す
function hold() {
  let resolve;
  const promise = new Promise((done) => {
    resolve = done;
  });
  return { promise: promise, resolve: resolve };
}

const csrfReply = (value = "token-1") => reply(200, { token: value, headerName: "X-CSRF-TOKEN" });
const user = (roles, displayName = "山田") => reply(200, { displayName: displayName, roles: roles });
const error = (status, code, message = "m") => reply(status, { code: code, message: message });

/* 申請の1件。変えたい項目だけを渡す */
function item(id, changes = {}) {
  return Object.assign({
    id: id, applicantName: "鈴木", amount: 100, content: "電車", status: "PENDING",
    handledByName: null, handledAt: null, appliedAt: "2026-12-20T00:00:00Z"
  }, changes);
}

/* ログインしている人の役割ごとの、ふつうの応答の一式。変えたい応答だけを上書きする */
function routes(roles, changes = {}) {
  return Object.assign({
    "GET /api/csrf-token": csrfReply(),
    "GET /api/me": user(roles),
    "GET /api/applications/mine": reply(200, []),
    "GET /api/applications/pending": reply(200, []),
    "GET /api/applications/3": reply(200, item(3)),
    "POST /api/logout": raw(204, "")
  }, changes);
}

/* ---- 画面を開く ---- */

/*
 * 画面を開く。
 *   routes:   "メソッド URL" と応答の組。応答は、上の形か、約束か、要求を受け取ってそれらを返す関数
 *   search:   URL の ? から後ろ
 *   flash:    開く前に保存場所に置く、操作の結果の印
 *   storage:  sessionStorage の代わりに使うもの(使えないときを作る)
 *   scripts:  読み込むプログラムを選ぶ関数(読み込みの失敗を作る)
 * 戻り値の画面は、応答を処理し終わっていない。settle() で落ち着くまで待つ。
 */
function open(screen, options = {}) {
  const page = PAGES[screen];
  const search = options.search === undefined ? "" : options.search;
  const virtualConsole = new VirtualConsole();
  virtualConsole.on("jsdomError", (found) => problems.push("画面の中の例外: " + found.message));
  const html = fs.readFileSync(path.join(STATIC_DIR, page), "utf8");
  const dom = new JSDOM(html, { url: "http://localhost/" + page + search, virtualConsole: virtualConsole });
  const real = dom.window;
  const document = real.document;

  // jsdom にない確かめの表示(dialog)の開け閉めを補う
  if (!real.HTMLDialogElement.prototype.showModal) {
    real.HTMLDialogElement.prototype.showModal = function () {
      this.open = true;
    };
    real.HTMLDialogElement.prototype.close = function () {
      this.open = false;
    };
  }
  if (options.flash !== undefined) {
    real.sessionStorage.setItem("expense.flash", options.flash);
  }

  const requests = [];
  const moves = [];
  const table = Object.assign({}, options.routes);

  // jsdom では画面の移動を動かせないので、呼ばれたことだけを記録する
  const location = {
    search: search,
    replace: (to) => moves.push("replace " + to),
    assign: (to) => moves.push("assign " + to),
    reload: () => moves.push("reload")
  };
  const win = { location: location, addEventListener: real.addEventListener.bind(real) };
  Object.defineProperty(win, "sessionStorage",
    { get: options.storage === undefined ? () => real.sessionStorage : options.storage });

  async function fetch(url, init) {
    const key = init.method + " " + url;
    requests.push({ key: key, url: url, method: init.method, headers: init.headers, body: init.body, init: init });
    let answer = table[key];
    if (answer === undefined) {
      problems.push("用意していない要求: " + key);
      throw new TypeError("no route");
    }
    if (typeof answer === "function") {
      answer = answer(init);
    }
    answer = await answer;
    if (answer.fail) {
      throw new TypeError("network");
    }
    return {
      status: answer.status,
      text: async () => {
        if (answer.textFails) {
          throw new TypeError("body");
        }
        return answer.text;
      }
    };
  }

  const sources = Array.from(document.querySelectorAll("script[src]"), (element) => element.getAttribute("src"));
  const wanted = options.scripts === undefined ? sources : sources.filter(options.scripts);
  for (const source of wanted) {
    const file = path.join(STATIC_DIR, source);
    // vm.compileFunction は、文字のプログラムを、名前を指定した引数を持つ関数にする。
    // filename を本番のファイルにすることで、通った分岐がそのファイルの分として数えられる
    const program = vm.compileFunction(fs.readFileSync(file, "utf8"),
      ["window", "document", "fetch", "URLSearchParams"], { filename: file });
    program(win, document, fetch, URLSearchParams);
  }

  const byId = (id) => document.getElementById(id);

  // 画面に出ているか。hidden の指定が先祖のどれにもなく、閉じた確かめの表示の中でもないこと。
  // 見た目の指定(CSS)の効き方は、ここでは確かめられない
  function visible(target) {
    let element = typeof target === "string" ? byId(target) : target;
    assert.ok(element, "要素がありません: " + target);
    for (; element !== null; element = element.parentElement) {
      if (element.hidden || (element.tagName === "DIALOG" && !element.open)) {
        return false;
      }
    }
    return true;
  }

  return {
    window: real,
    document: document,
    win: win,
    requests: requests,
    moves: moves,
    byId: byId,
    visible: visible,
    text: (id) => byId(id).textContent,
    // 出ている文。出ていなければ null
    shown: (id) => (visible(id) ? byId(id).textContent : null),
    set: (key, answer) => {
      table[key] = answer;
    },
    sent: (key) => requests.filter((request) => request.key === key),
    keys: () => requests.map((request) => request.key),
    type: (id, value) => {
      byId(id).value = value;
    },
    click: async (target) => {
      (typeof target === "string" ? byId(target) : target).click();
      await settle();
    },
    // 送信の出来事を起こす。ブラウザーの既定の送信が止められていることも確かめる
    submit: async (id) => {
      const event = new real.Event("submit", { bubbles: true, cancelable: true });
      byId(id).dispatchEvent(event);
      assert.strictEqual(event.defaultPrevented, true, "既定の送信が止められていません: " + id);
      await settle();
    },
    button: (formId) => byId(formId).querySelector("button"),
    // 一覧の表の中身(行ごとの、欄の文字)
    rows: () => Array.from(document.querySelectorAll("#rows tr"),
      (row) => Array.from(row.cells, (cell) => cell.textContent)),
    // 上部の、出ているリンクと操作の文字(画面の並びの順)
    header: () => Array.from(document.querySelectorAll("header a, header button"))
      .filter((element) => visible(element))
      .map((element) => element.textContent),
    // 出ている入力の欄とボタン
    controls: () => Array.from(document.querySelectorAll("input, textarea, button")).filter(visible),
    // 保存場所の中身のすべて
    storage: () => {
      const saved = {};
      for (const store of [real.sessionStorage, real.localStorage]) {
        for (let i = 0; i < store.length; i++) {
          saved[store.key(i)] = store.getItem(store.key(i));
        }
      }
      return saved;
    }
  };
}

/* 画面を開いて、落ち着くまで待つ */
async function opened(screen, options) {
  const page = open(screen, options);
  await settle();
  return page;
}

module.exports = {
  PAGES, TEXT, STATIC_DIR, settle, reply, raw, networkFailure, unreadableBody, hold, csrfReply, user, error, item,
  routes, open, opened
};
