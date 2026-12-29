// Google Cloud の道具（gcloud、bq、gsutil）に関する見分けをまとめた部品。
// 使うのは、会話全体の hook（gcloud-guard.js）だけ。各役の hook には、同じ見分けを置かない。
// 存在理由: 「何が道具の呼び出しか」の見分けを、「止めるか、確認の画面を出すか」の判断と分けて置くため。
// コマンドの文面の分け方は、Git と gh の守りと共通なので、command-calls.js に置く。
// ここは見分けるだけで、コマンドを実行しない。止めるかどうかは、呼ぶ側の hook が決める。
//
// この守りは、工程の最低限の守りと、うっかりの事故を防ぐためのものである。
// 変数に名前を入れる、node などの中から呼ぶ、といった、わざと書き方を変える形は対象にしない。

'use strict';

const { findCalls } = require('./command-calls.js');

// 対象の道具の名前。
const TOOLS = new Set(['gcloud', 'bq', 'gsutil']);

// コマンドの文面に、道具の呼び出しがあるか。名前が文章やパスに出てくるだけでは、当たらない。
// next() は、findCalls が渡す1つ目を求める書き方で、1つもなければ done が true になる。
function findCloudCall(command) {
  return !findCalls(command, TOOLS).next().done;
}

// gcloud がログインの情報を保存するフォルダのパスが、文字列に含まれるか。
//   Windows: %APPDATA%\gcloud（$APPDATA、$env:APPDATA、C:\Users\…\AppData\Roaming\gcloud などの書き方）
//   WSL、Linux、macOS: ~/.config/gcloud
//   置き場所を変える環境変数 CLOUDSDK_CONFIG を使った形
// 引用符を取り除き、\ を / にそろえてから調べる。
// (?![\w.-]) は「後ろに名前の続きの文字がない」の意味（gcloud-guard のような別の名前に当てないため）。
function mentionsCredentialFolder(text) {
  const s = text.replace(/["'`]/g, '').replace(/\\/g, '/').replace(/\/{2,}/g, '/').toLowerCase();
  return [
    /appdata[%}]?\/(roaming\/)?gcloud(?![\w.-])/,
    /appdata[%}]?\s+(-childpath\s+)?gcloud(?![\w.-])/, // Join-Path $env:APPDATA gcloud の形
    /\.config\/gcloud(?![\w.-])/,
    /(\$|\$env:|\$\{|\$\{env:|%)cloudsdk_config[%}]?/,
  ].some((pattern) => pattern.test(s));
}

module.exports = { findCloudCall, mentionsCredentialFolder };
