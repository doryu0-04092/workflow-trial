/*
 * 役割: S-4 申請中の申請の一覧の画面の動き(API-3、API-6、API-10)。
 * 存在理由: 申請中の申請を読み込んで、番号の小さい順に表示するため。
 */
(function () {
  "use strict";

  const app = window.Expense;

  app.openScreen(["APPROVER"], async function () {
    const items = await app.load("/api/applications/pending", app.isPending, false);
    return function () {
      app.renderList(items, [
        { field: "id", label: "申請の番号" },
        { field: "applicantName", label: "申請者" },
        { field: "amount", label: "金額" },
        { field: "content", label: "内容" },
        { field: "appliedAt", label: "申請した日時" }
      ]);
    };
  });
})();
