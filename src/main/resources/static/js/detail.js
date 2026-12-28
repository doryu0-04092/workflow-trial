/*
 * 役割: S-5 申請の詳細の画面の動き(API-3、API-5、API-7、API-8、API-9、API-10)。
 * 存在理由: 詳細の表示と、確かめを挟んだ承認と却下を受け持つため。
 */
(function () {
  "use strict";

  const app = window.Expense;
  const dialog = app.byId("confirm");
  const approveButton = app.byId("approve-form").querySelector("button");
  const rejectButton = app.byId("reject-form").querySelector("button");

  let application = null; // 表示している申請
  let user = null; // ログインしている人
  let decision = null; // 確かめの表示で選んでいる操作(approve か reject)
  let sending = false;

  // URL の ?id= の番号。数字だけでない値と、指定がないときは null
  function requestedId() {
    const value = new URLSearchParams(window.location.search).get("id");
    return value !== null && /^[0-9]+$/.test(value) ? value : null;
  }

  function showNotFound() {
    app.byId("detail").hidden = true;
    app.byId("actions").hidden = true;
    app.showForRoles(app.byId("not-found"), user);
    app.byId("not-found").hidden = false;
  }

  function showDetail(own) {
    document.querySelectorAll("#detail td[data-field]").forEach(function (cell) {
      app.fillCell(cell, cell.getAttribute("data-field"), application);
    });
    // 承認者が他人の申請を見るときは、扱った承認者と日時の行を出さない
    document.querySelectorAll("#detail tr.handled").forEach(function (row) {
      row.hidden = !own;
    });
    const back = app.byId(own ? "back-mine" : "back-pending");
    back.hidden = false;
    app.byId("actions").hidden =
        own || application.status !== "PENDING" || !app.hasRole(user, "APPROVER");
    app.byId("detail").hidden = false;
  }

  function setBusy(busy) {
    sending = busy;
    approveButton.disabled = busy;
    rejectButton.disabled = busy;
  }

  // 確かめの表示を出す。開いたときは「やめる」が選ばれた状態にする
  function askConfirmation(action) {
    if (sending) {
      return;
    }
    decision = action;
    const approve = action === "approve";
    app.byId("confirm-title").textContent = approve ? "この申請を承認しますか。" : "この申請を却下しますか。";
    app.byId("confirm-id").textContent = String(application.id);
    app.byId("confirm-applicant").textContent = application.applicantName;
    app.byId("confirm-amount").textContent = app.formatAmount(application.amount);
    app.byId("confirm-content").textContent = application.content;
    const ok = app.byId("confirm-ok");
    ok.textContent = approve ? "承認する" : "却下する";
    ok.className = approve ? "" : "danger";
    dialog.showModal();
    app.byId("confirm-cancel").focus();
  }

  async function handleError(result) {
    if (app.isError(result, 404, "E-4")) {
      showNotFound(); // 「指定された申請はありません。」を出し、申請の中身と操作を消す
    } else if ((app.isError(result, 409, "E-5") || app.isError(result, 403, "E-6"))
        && typeof result.data.message === "string") {
      app.showMessage(result.data.message);
      app.byId("actions").hidden = true;
    } else {
      await app.handleSendError(result, true);
    }
  }

  async function decide() {
    const action = decision;
    dialog.close();
    if (sending) {
      return;
    }
    setBusy(true);
    app.clearErrors();
    const id = String(application.id);
    const result = await app.send("POST", "/api/applications/" + id + "/" + action);
    const expected = action === "approve" ? "APPROVED" : "REJECTED";
    if (result.status === 200 && app.isObject(result.data) && result.data.status === expected) {
      app.setFlash(action === "approve" ? "approved" : "rejected", id);
      window.location.assign("/s4-pending.html");
      return;
    }
    await handleError(result);
    setBusy(false);
  }

  app.byId("approve-form").addEventListener("submit", function (event) {
    event.preventDefault(); // 送信を止めて、確かめの表示を挟む
    askConfirmation("approve");
  });
  app.byId("reject-form").addEventListener("submit", function (event) {
    event.preventDefault();
    askConfirmation("reject");
  });
  app.byId("confirm-cancel").addEventListener("click", function () {
    dialog.close();
  });
  app.byId("confirm-ok").addEventListener("click", decide);

  app.openScreen(["APPLICANT", "APPROVER"], async function (userReady) {
    const id = requestedId();
    if (id === null) {
      user = await userReady;
      return showNotFound; // 詳細の API は呼ばない
    }
    const detailReady = app.startEarly(app.load("/api/applications/" + id, app.isDetail, true));
    // 自分の一覧(API-5)は申請者しか使えないので、役割が分かってから始める。詳細の応答は待たない。
    // 自分の申請かは、自分の一覧に番号があるかで見分ける(表示の名前では比べない)
    const mineReady = app.startEarly(userReady.then(function (me) {
      return app.hasRole(me, "APPLICANT") ? app.load("/api/applications/mine", app.isMine, false) : [];
    }));
    user = await userReady;
    // 失敗は、詳細、自分の一覧の順に扱う
    const found = await detailReady;
    const mine = await mineReady;
    if (found === null) {
      return showNotFound;
    }
    application = found;
    return function () {
      showDetail(mine.some(function (item) { return item.id === found.id; }));
    };
  });
})();
