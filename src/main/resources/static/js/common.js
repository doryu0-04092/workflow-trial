/*
 * 役割: 5つの画面で共通の動き(API の呼び出し、CSRF トークンの持ち方、画面の上部、ログアウト、エラーの見せ方、
 * 操作の結果の受け渡し)を受け持つ。
 * 存在理由: 守りの決まりとエラーの見せ方を1か所にまとめ、画面ごとのずれをなくすため。
 * 決まり:
 *   - データは textContent で入れる(画面の部品として解釈させない)。
 *   - CSRF トークンは、このプログラムの変数にだけ持つ。URL にもブラウザーの保存場所にも置かない。
 */
// (function () { ... })() は、中の名前を外に出さないための書き方
(function () {
  "use strict"; // 宣言していない変数への代入などを、エラーにする指定

  const ROLE_NAMES = { APPLICANT: "申請者", APPROVER: "承認者" };
  const STATUS_NAMES = { PENDING: "申請中", APPROVED: "承認済み", REJECTED: "却下" };
  const NO_RECORD = "記録なし";

  /* E-7 の欄ごとの文 */
  const FIELD_MESSAGES = {
    loginName: "ログインの名前を、100文字までで入力してください。",
    password: "パスワードを、128文字までで入力してください。",
    amount: "金額は、1円以上 1,000,000円以下の整数で入力してください。",
    content: "内容を、200文字までで入力してください。空白だけでは申請できません。"
  };

  const LOAD_FAILED = "読み込みに失敗しました。読み込み直してください。";
  const SEND_AGAIN = "送信できませんでした。もう一度操作してください。";
  const UNKNOWN_FAILURE = "通信に失敗したか、応答を読めませんでした。";
  const CHECK_LIST = "できたかどうかを、一覧で確かめてください。";
  const SERVER_FAILURE = "エラーが起きました。問い合わせ番号: ";

  /* 操作の結果を画面の間で渡す印。種類と申請の番号(数字だけ)の形しか使わない */
  const FLASH_KEY = "expense.flash";
  const FLASH_FORM = /^(applied|approved|rejected):([0-9]+)$/;

  /* CSRF トークン(受け取るまでは null) */
  let csrf = null;

  function byId(id) {
    return document.getElementById(id);
  }

  function show(element, text) {
    element.textContent = text;
    element.hidden = false;
  }

  /* ---- API の呼び出し ---- */

  // API を呼び、状態コードと本文を返す。通信の失敗は状態コード 0、本文を読めないときの本文は null。
  // async と await は、応答を待ってから次の行に進む書き方
  async function send(method, path, body) {
    const headers = {};
    if (body !== undefined) {
      headers["Content-Type"] = "application/json";
    }
    try {
      if (method !== "GET" && csrf !== null) {
        headers[csrf.headerName] = csrf.token;
      }
      const response = await fetch(path, {
        method: method,
        headers: headers,
        body: body === undefined ? undefined : JSON.stringify(body),
        credentials: "same-origin",
        cache: "no-store",
        redirect: "error"
      });
      const text = await response.text();
      return { status: response.status, data: parse(text) };
    } catch (error) {
      return { status: 0, data: null };
    }
  }

  function parse(text) {
    try {
      return JSON.parse(text);
    } catch (error) {
      return null;
    }
  }

  function isObject(value) {
    return value !== null && typeof value === "object" && !Array.isArray(value);
  }

  // 仕様のエラー(状態コードと記号の組)かどうか
  function isError(result, status, code) {
    return result.status === status && isObject(result.data) && result.data.code === code;
  }

  // CSRF トークンを受け取って覚える。受け取れたら true
  async function fetchToken() {
    const result = await send("GET", "/api/csrf-token");
    const data = result.data;
    if (result.status === 200 && isObject(data) && typeof data.token === "string" && data.token !== ""
        && typeof data.headerName === "string" && data.headerName !== "") {
      csrf = { token: data.token, headerName: data.headerName };
      return true;
    }
    return false;
  }

  /* ---- 応答の形の確かめ(思わない形は、読み込みの失敗にする) ---- */

  // hasOwnProperty.call は、その名前を自分で持っているかを調べる(初めからある名前を数えない)
  function has(map, key) {
    return typeof key === "string" && Object.prototype.hasOwnProperty.call(map, key);
  }

  function isNumber(value) {
    return Number.isSafeInteger(value) && value >= 0;
  }

  function isUser(data) {
    return isObject(data) && typeof data.displayName === "string" && Array.isArray(data.roles)
        && data.roles.every(function (role) { return has(ROLE_NAMES, role); });
  }

  // 日時の項目は、null か、日時として読める文字
  function isDateTimeOrNull(value) {
    return value === null || (typeof value === "string" && !Number.isNaN(Date.parse(value)));
  }

  function isHandled(data) {
    return (data.handledByName === null || typeof data.handledByName === "string")
        && isDateTimeOrNull(data.handledAt);
  }

  function isItem(data) {
    return isObject(data) && isNumber(data.id) && isNumber(data.amount) && typeof data.content === "string"
        && isDateTimeOrNull(data.appliedAt);
  }

  function isMine(data) {
    return Array.isArray(data) && data.every(function (item) {
      return isItem(item) && has(STATUS_NAMES, item.status) && isHandled(item);
    });
  }

  function isPending(data) {
    return Array.isArray(data) && data.every(function (item) {
      return isItem(item) && typeof item.applicantName === "string";
    });
  }

  function isDetail(data) {
    return isItem(data) && typeof data.applicantName === "string" && has(STATUS_NAMES, data.status)
        && isHandled(data);
  }

  /* ---- 表示の形 ---- */

  function formatAmount(amount) {
    return amount.toLocaleString("ja-JP") + "円";
  }

  // UTC の日時の文字列を、日本時間(UTC+9)の yyyy-MM-dd HH:mm にする
  function formatDateTime(iso) {
    const shifted = new Date(Date.parse(iso) + 9 * 60 * 60 * 1000);
    return shifted.toISOString().slice(0, 16).replace("T", " ");
  }

  /* ---- 画面の移動と、操作の結果の受け渡し ---- */

  // ログインの画面に移る。「戻る」で今の画面に戻らないように、履歴を置き換える
  function toLogin() {
    window.location.replace("/index.html");
  }

  // 印を読んで、すぐ消す。保存場所が使えないときや、決まった形でないときは null
  function takeFlash() {
    try {
      const value = window.sessionStorage.getItem(FLASH_KEY);
      window.sessionStorage.removeItem(FLASH_KEY);
      const found = FLASH_FORM.exec(value === null ? "" : value);
      return found === null ? null : { kind: found[1], id: found[2] };
    } catch (error) {
      return null;
    }
  }

  // 保存できなくても、操作の流れは続ける(結果が表示されないだけ)
  function setFlash(kind, id) {
    try {
      window.sessionStorage.setItem(FLASH_KEY, kind + ":" + id);
    } catch (error) {
      // 何もしない
    }
  }

  function flashText(flash) {
    if (flash.kind === "applied") {
      return "申請しました。申請の番号は " + flash.id + " です。";
    }
    const action = flash.kind === "approved" ? "承認" : "却下";
    return "申請の番号 " + flash.id + " を" + action + "しました。";
  }

  /* ---- メッセージと欄のエラー ---- */

  function showMessage(text) {
    show(byId("message"), text);
  }

  function clearErrors() {
    byId("message").hidden = true;
    byId("message").textContent = "";
    document.querySelectorAll(".field-error").forEach(function (element) {
      element.hidden = true;
      element.textContent = "";
    });
    document.querySelectorAll("[aria-invalid]").forEach(function (element) {
      element.removeAttribute("aria-invalid");
    });
  }

  function showFieldError(field) {
    show(byId(field + "-error"), FIELD_MESSAGES[field]);
    // 内容の欄の id は content-field(content は画面の中身の入れ物の id)
    byId(field === "content" ? "content-field" : field).setAttribute("aria-invalid", "true");
  }

  // E-7 の欄ごとの文を出す。出せる欄が1つもなければ false
  function showFieldErrors(result, allowed) {
    const fields = isError(result, 400, "E-7") && Array.isArray(result.data.fields)
        ? result.data.fields.filter(function (field) { return allowed.indexOf(field) !== -1; })
        : [];
    fields.forEach(showFieldError);
    return fields.length > 0;
  }

  // 500 は問い合わせ番号を添え、ほかは決まった文を出す
  function showFailure(result, checkList) {
    if (result.status === 500 && isObject(result.data) && typeof result.data.inquiryId === "string") {
      showMessage(SERVER_FAILURE + result.data.inquiryId);
    } else {
      showMessage(checkList ? UNKNOWN_FAILURE + CHECK_LIST : UNKNOWN_FAILURE);
    }
  }

  // ログインのあとの画面で、送信が失敗したときの共通の扱い。checkList は、申請・承認・却下の送信なら true
  async function handleSendError(result, checkList) {
    if (isError(result, 403, "E-1")) {
      const me = await send("GET", "/api/me");
      if (isError(me, 401, "E-2")) {
        toLogin();
      } else if (me.status === 200 && await fetchToken()) {
        showMessage(SEND_AGAIN);
      } else {
        showFailure(me, false);
      }
    } else if (isError(result, 401, "E-2")) {
      toLogin();
    } else if ((isError(result, 403, "E-3") || isError(result, 413, "E-9"))
        && typeof result.data.message === "string") {
      showMessage(result.data.message);
    } else {
      showFailure(result, checkList);
    }
  }

  /* ---- 画面を開いたときの読み込み(S-2〜S-5) ---- */

  // 読み込みができなかったことを表す。login が true なら、ログインの画面に移る
  function loadProblem(login) {
    return { login: login };
  }

  // 一覧や詳細を読む。notFound が true なら、E-4 のときに null を返す
  async function load(path, isValid, notFound) {
    const result = await send("GET", path);
    if (result.status === 200 && isValid(result.data)) {
      return result.data;
    }
    if (notFound && isError(result, 404, "E-4")) {
      return null;
    }
    throw loadProblem(isError(result, 401, "E-2"));
  }

  function hasRole(user, role) {
    return user.roles.indexOf(role) !== -1;
  }

  // その人のホーム(ログインのあとに最初に出る画面)。申請者の役割があれば S-2、承認者の役割だけなら S-4
  function homePath(user) {
    return hasRole(user, "APPLICANT") ? "/s2-my-applications.html" : "/s4-pending.html";
  }

  // 持っていない役割向けの部分(data-role の指定)は出さない
  function showForRoles(container, user) {
    container.querySelectorAll("[data-role]").forEach(function (element) {
      element.hidden = !hasRole(user, element.getAttribute("data-role"));
    });
  }

  function showHeader(user) {
    byId("displayName").textContent = user.displayName;
    byId("roles").textContent = user.roles.map(function (role) { return ROLE_NAMES[role]; }).join("・");
    byId("user-info").hidden = false;
    showNav(user);
    setUpLogout();
  }

  // 上部のリンク(ホーム、役割で使える一覧)を出す。行き先は、プログラムと HTML に書いた決まった値だけ。
  // 出し分けは見た目のためだけで、守りはサーバーの許可に頼る
  function showNav(user) {
    const nav = byId("nav");
    byId("nav-home").href = homePath(user);
    showForRoles(nav, user);
    nav.hidden = false;
  }

  function setUpLogout() {
    const form = byId("logout-form");
    const button = form.querySelector("button");
    let sending = false;
    form.addEventListener("submit", async function (event) {
      event.preventDefault(); // ブラウザーの既定の送信を止めて、API を呼ぶ
      if (sending) {
        return;
      }
      sending = true;
      button.disabled = true;
      byId("message").hidden = true;
      const result = await send("POST", "/api/logout");
      if (result.status === 204) {
        takeFlash();
        window.location.assign("/index.html");
        return;
      }
      await handleSendError(result, false);
      sending = false;
      button.disabled = false;
    });
    form.hidden = false;
  }

  // 先に始めて、あとで結果を確かめる約束(Promise)に、その場で受け手を付ける。
  // 確かめる前に失敗しても、受け取り手のない失敗にしないため。あとで await すれば、同じ失敗が伝わる
  function startEarly(promise) {
    promise.catch(function () {});
    return promise;
  }

  /*
   * ログインのあとの画面を開く。roles は、この画面を使える役割。
   * prepare は、自分の情報の約束を受け取り、中身の読み込みを始めて、画面に入れる関数を返す。
   * CSRF トークン、自分の情報、中身は同時に読み込みを始め、CSRF トークン、自分の情報、役割、中身の順に確かめる。
   * 失敗と決まったら、残りの応答は待たない。
   * すべて読み込めるまで、中身と操作は出さない。
   */
  async function openScreen(roles, prepare) {
    const flash = takeFlash(); // API を呼ぶ前に読んで消す
    try {
      const tokenReady = startEarly(fetchToken());
      const userReady = startEarly(load("/api/me", isUser, false));
      const renderReady = startEarly(prepare(userReady));
      if (!await tokenReady) {
        throw loadProblem(false);
      }
      const user = await userReady;
      if (!roles.some(function (role) { return hasRole(user, role); })) {
        showHeader(user);
        showForRoles(byId("not-allowed"), user);
        byId("not-allowed").hidden = false;
        return;
      }
      const render = await renderReady;
      render();
      showHeader(user);
      byId("content").hidden = false;
      if (flash !== null && byId("notice") !== null) {
        show(byId("notice"), flashText(flash));
      }
    } catch (problem) {
      if (problem.login === true) {
        toLogin();
      } else {
        show(byId("load-error"), LOAD_FAILED);
      }
    }
  }

  /* 一覧の表(S-2、S-4)。受け取った並びによらず、番号の数の小さい順に並べる */
  function renderList(items, columns) {
    const body = byId("rows");
    // slice で写しを作ってから並べ替える
    items.slice().sort(function (a, b) { return a.id - b.id; }).forEach(function (item) {
      const row = document.createElement("tr");
      row.setAttribute("role", "row");
      columns.forEach(function (column) {
        const cell = document.createElement("td");
        cell.setAttribute("role", "cell");
        cell.setAttribute("data-field", column.field);
        cell.setAttribute("data-label", column.label); // 幅の狭い画面で、値の前に出す
        fillCell(cell, column.field, item);
        row.appendChild(cell);
      });
      body.appendChild(row);
    });
    byId("table").hidden = items.length === 0;
    byId("empty").hidden = items.length !== 0;
  }

  // 1つの欄に、API の項目の値を入れる
  function fillCell(cell, field, item) {
    const value = item[field];
    if (field === "id" && cell.tagName === "TD" && cell.hasAttribute("data-label")) {
      const number = String(value);
      const link = document.createElement("a");
      // 番号は、数字だけと確かめてから使う
      if (/^[0-9]+$/.test(number)) {
        link.href = "/s5-detail.html?id=" + number;
      }
      link.textContent = number;
      cell.appendChild(link);
    } else if (field === "status") {
      const badge = document.createElement("span");
      badge.className = "status-badge";
      badge.textContent = STATUS_NAMES[value];
      cell.setAttribute("data-value", value);
      cell.appendChild(badge);
    } else if (field === "amount") {
      cell.textContent = formatAmount(value);
    } else if (field === "handledAt") {
      cell.textContent = value === null ? "" : formatDateTime(value);
    } else if (field === "appliedAt") {
      // 申請した日時がないのは、日時を残す前の版が受け付けた申請。空欄にせず、残っていないことを出す
      cell.textContent = value === null ? NO_RECORD : formatDateTime(value);
    } else {
      cell.textContent = value === null ? "" : String(value);
    }
  }

  // 「戻る」で画面がそのまま復元されたときは、前の中身を隠して読み込み直す
  window.addEventListener("pageshow", function (event) {
    if (event.persisted) {
      document.body.hidden = true;
      window.location.reload();
    }
  });

  // 画面ごとのプログラムが使うものだけを、window.Expense にまとめて出す
  window.Expense = {
    LOAD_FAILED: LOAD_FAILED,
    byId: byId,
    show: show,
    send: send,
    isObject: isObject,
    isError: isError,
    isNumber: isNumber,
    isUser: isUser,
    isMine: isMine,
    isPending: isPending,
    isDetail: isDetail,
    fetchToken: fetchToken,
    takeFlash: takeFlash,
    setFlash: setFlash,
    showMessage: showMessage,
    clearErrors: clearErrors,
    showFieldError: showFieldError,
    showFieldErrors: showFieldErrors,
    showFailure: showFailure,
    handleSendError: handleSendError,
    load: load,
    startEarly: startEarly,
    hasRole: hasRole,
    homePath: homePath,
    showForRoles: showForRoles,
    openScreen: openScreen,
    renderList: renderList,
    fillCell: fillCell,
    formatAmount: formatAmount
  };
})();
