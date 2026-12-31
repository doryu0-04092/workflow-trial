/*
 * 役割: S-2 自分の申請の一覧の画面の動き(API-3、API-5、API-10)。
 * 存在理由: 自分の申請を読み込んで、番号の小さい順に表示するため。
 */
(function () {
  "use strict";

  const app = window.Expense;

  app.openScreen(["APPLICANT"], async function () {
    const items = await app.load("/api/applications/mine", app.isMine, false);
    return function () {
      app.renderList(items, [
        { field: "id", label: "申請の番号" },
        { field: "amount", label: "金額" },
        { field: "content", label: "内容" },
        { field: "appliedAt", label: "申請した日時" },
        { field: "status", label: "申請の状態" },
        { field: "handledByName", label: "扱った承認者" },
        { field: "handledAt", label: "扱った日時" }
      ]);
    };
  });
})();
