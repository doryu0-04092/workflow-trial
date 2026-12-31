/*
 * 役割: S-1 ログインの画面の動き(API-10、API-1)。
 * 存在理由: ログインの送信と、役割に応じた移り先(ホーム。決め方は common.js)、失敗の表示を受け持つため。
 */
(function () {
  "use strict";

  const app = window.Expense;
  const form = app.byId("login-form");
  const button = form.querySelector("button");
  let sending = false;

  // E-1 は、ログインの状態を確かめずに、CSRF トークンを受け取り直す
  async function handleError(result) {
    if (app.isError(result, 403, "E-1")) {
      if (await app.fetchToken()) {
        app.showMessage("もう一度ログインしてください。");
      } else {
        app.showFailure(result, false);
      }
    } else if (app.isError(result, 401, "E-8")) {
      app.showMessage("ログインできません。"); // 理由で分けない
    } else if (app.isError(result, 413, "E-9") && typeof result.data.message === "string") {
      app.showMessage(result.data.message); // 大きすぎる入力。打ち込んだ値は残る
    } else if (!app.showFieldErrors(result, ["loginName", "password"])) {
      app.showFailure(result, false);
    }
  }

  form.addEventListener("submit", async function (event) {
    event.preventDefault(); // ブラウザーの既定の送信を止めて、API を呼ぶ
    if (sending) {
      return;
    }
    sending = true;
    button.disabled = true;
    app.clearErrors();
    const result = await app.send("POST", "/api/login", {
      loginName: app.byId("loginName").value,
      password: app.byId("password").value
    });
    if (result.status === 200 && app.isUser(result.data) && result.data.roles.length > 0) {
      app.takeFlash();
      app.byId("password").value = "";
      window.location.assign(app.homePath(result.data));
      return;
    }
    await handleError(result);
    sending = false;
    button.disabled = false;
  });

  // ログイン済みの人が開いても、入力の欄を出す
  async function open() {
    app.takeFlash();
    if (await app.fetchToken()) {
      form.hidden = false;
    } else {
      app.show(app.byId("load-error"), app.LOAD_FAILED);
    }
  }

  open();
})();
