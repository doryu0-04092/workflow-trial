/*
 * 役割: S-3 経費の申請の画面の動き(API-3、API-4、API-10)。
 * 存在理由: 申請の送信と、正しくない欄の表示を受け持つため。
 */
(function () {
  "use strict";

  const app = window.Expense;
  const form = app.byId("application-form");
  const button = form.querySelector("button");
  let sending = false;

  // 前後の空白を除いて半角の数字だけのものを数にする。数にできなければ null。
  // 範囲(1円以上 1,000,000円以下)の判定は、サーバーに任せる
  function amountValue(text) {
    const trimmed = text.trim();
    if (!/^[0-9]+$/.test(trimmed)) {
      return null;
    }
    const value = Number(trimmed);
    return value <= Number.MAX_SAFE_INTEGER ? value : null;
  }

  async function handleError(result) {
    if (!app.showFieldErrors(result, ["amount", "content"])) {
      await app.handleSendError(result, true);
    }
  }

  form.addEventListener("submit", async function (event) {
    event.preventDefault(); // ブラウザーの既定の送信を止めて、API を呼ぶ
    if (sending) {
      return;
    }
    app.clearErrors();
    const amount = amountValue(app.byId("amount").value);
    if (amount === null) {
      app.showFieldError("amount");
      app.byId("amount").focus();
      return;
    }
    sending = true;
    button.disabled = true;
    const result = await app.send("POST", "/api/applications",
        { amount: amount, content: app.byId("content-field").value });
    if (result.status === 201 && app.isObject(result.data) && app.isNumber(result.data.id)) {
      app.setFlash("applied", result.data.id);
      window.location.assign("/s2-my-applications.html");
      return;
    }
    await handleError(result);
    sending = false;
    button.disabled = false;
  });

  app.openScreen(["APPLICANT"], async function () {
    return function () {
      form.hidden = false;
    };
  });
})();
