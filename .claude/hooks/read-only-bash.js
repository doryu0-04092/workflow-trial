// 検証役（verifier）とセキュリティ確認役（security-reviewer）のシェルを、読むだけのコマンドに限る hook のスクリプト。
// Claude Code は、シェルのコマンドを実行する前に、このスクリプトを呼ぶ（PreToolUse）。
// 標準入力に JSON が渡され、コマンドの文面は tool_input.command にある。
// 終了コード 2 で終わると、そのコマンドは実行されず、標準エラーの文が理由として伝わる。
// このスクリプトは、コマンドを実行しない。文面を調べて、通すか止めるかを決めるだけである。
// 壊す役の守り（breaker-guard.js）と守りの実装役の守り（block-publish.js）も、読むだけのコマンドの判定に、このスクリプトを使う。
// gcloud がログインの情報を保存するフォルダを読む操作は、ここでは見ない。
// 会話全体に掛けた守り（gcloud-guard.js）が、どの役の操作でも止める。
//
// 通すのは次のものだけで、ほかはすべて止める。
//   git の diff・log・show・status・ls-files・rev-parse・blame・grep
//   gh の run list・run view・pr checks（GitHub の CI の結果と記録を読むもの）
//   grep、ls、cat、head、tail、wc、cut、diff、cd
//   これらを ; && || | でつないだ形
// 通すコマンドでも、次の形は止める。
//   書き出し（>）、改行、変数（$）と置き換え（$( … )、バッククォート、<( … )）、{ … } の展開、& で後ろで動かす形、閉じていない引用符
//   git の --output と、git grep の -O（--open-files-in-pager）
//   gh の --web（run view と pr checks では、短い形の -w も）、--watch、--fail-fast
//   - で始まる語に、引用符の外のワイルドカード（* ? [）が付いた形

// 捕まえていない例外や、処理されなかった Promise の失敗で、止める側に倒すための受け皿。
// Claude Code は、終了コードが 2 のときだけコマンドを止める。
// 想定外の例外で node が落ちると終了コードは 1 になり、コマンドが止まらずに通ってしまう。
// そこで、どんな異常でも、理由を出して終了コード 2 で終わるようにする。
function failClosed(error) {
  const message = error && error.message ? error.message : String(error);
  console.error('hook の中で想定外の異常が起きたため、止めました: ' + message);
  process.exit(2);
}
process.on('uncaughtException', failClosed);
process.on('unhandledRejection', failClosed);

// 止める理由を標準エラーに書いて、終了コード 2 で終わる。
function block(reason) {
  console.error('止めました: ' + reason);
  process.exit(2);
}

// $'…' の中の、\ で始まる 1 つの書き方を、シェル（bash）と同じ結果の文字に展開する。
//   command: コマンドの文面全体、i: \ の次の文字の位置。
//   戻り値: { text: 展開した文字, length: \ の次から読み進めた文字数 }。展開できない書き方なら、その場で止める。
// 対応する書き方: \a \b \e \E \f \n \r \t \v \\ \' \" \?、\nnn（8進数 1〜3桁）、\xHH（16進数 1〜2桁）、
//   \uHHHH（16進数 1〜4桁）、\UHHHHHHHH（16進数 1〜8桁）。
// 文字コードが 0（NUL）になる書き方は、シェルが文字列をそこで切り詰めるので、止める。
// \c（制御文字）や、一覧にない書き方（\q など）は、展開した結果を確実に求められないので、止める。
function expandAnsiCEscape(command, i) {
  const simple = {
    a: '\x07', b: '\b', e: '\x1b', E: '\x1b', f: '\f', n: '\n', r: '\r', t: '\t', v: '\v',
    '\\': '\\', "'": "'", '"': '"', '?': '?',
  };
  const ch = command[i];
  if (ch === undefined) block("$'…' の中が \\ で終わっています");
  if (Object.prototype.hasOwnProperty.call(simple, ch)) {
    return { text: simple[ch], length: 1 };
  }
  // 桁数の上限つきで、指定した種類の数字を読む。 [0-7] や [0-9a-fA-F] は「その文字のどれか」の意味。
  const readDigits = (start, pattern, max) => {
    let n = 0;
    while (n < max && start + n < command.length && pattern.test(command[start + n])) n++;
    return command.slice(start, start + n);
  };
  let digits = '';
  let value = 0;
  let consumed = 0;
  if (/[0-7]/.test(ch)) {
    digits = readDigits(i, /[0-7]/, 3);
    value = parseInt(digits, 8) & 0xff; // シェルは 8 ビットに切り詰める（\777 は 0xFF）。
    consumed = digits.length;
  } else if (ch === 'x' || ch === 'u' || ch === 'U') {
    const max = ch === 'x' ? 2 : ch === 'u' ? 4 : 8;
    digits = readDigits(i + 1, /[0-9a-fA-F]/, max);
    if (digits.length === 0) block("$'…' の中の \\" + ch + " の後ろに16進数がありません（展開できません）");
    value = parseInt(digits, 16);
    consumed = 1 + digits.length;
  } else {
    block("$'…' の中の \\" + ch + " は展開できない書き方です");
  }
  if (value === 0) block("$'…' の中に、文字コード 0（NUL）になる書き方があります");
  if (value > 0x10ffff) block("$'…' の中に、文字コードの範囲を超える書き方があります");
  return { text: String.fromCodePoint(value), length: consumed };
}

// コマンドの文面を、シェルと同じ結果になるように「コマンドごとの語の並び」に分ける。
// 戻り値は、コマンドの配列。各コマンドは、語の配列で、語は { value, glob } の形。
//   value: 引用符・\・$'…' を処理して展開したあとの文字列（シェルがプログラムに渡す引数と同じ）。
//   glob: 引用符の外に、ファイル名の展開の文字（* ? [）があったか。
// オプションの検査や許す一覧の判定は、この展開したあとの value に対して行う
// （$'--output=x' のように、引用符でオプションの名前を隠す書き方を見抜くため）。
//
// コマンドの区切りは、引用符の外にある ; && || | 。引用符の中の文字は区切りとして扱わない
// （grep -c 'a\|b' のような正当な書き方を止めないため）。
// 文字を1つずつ読み、いま単引用符・二重引用符・$'…' のどの中にいるかを覚えながら進む。
// 次のものがあれば、シェルの展開や実行で別のものになりうるので、その場で止める。
//   - コマンドの置き換え（$(…) とバッククォート）。二重引用符の中でも実行されるので、そこでも止める。
//     単引用符と $'…' の中では実行されないので、止めない。
//   - 変数やパラメータの展開（$x、${…}、$"…"、$1、$? など）。引用符の外と二重引用符の中で止める。
//     単引用符と $'…' の中の $ は、ただの文字なので止めない。$'…' の始まりの $' だけは、引用符として扱う。
//   - プロセスの置き換え（<(…)）。引用符の外だけで有効なので、引用符の外だけ止める。
//   - ブレース展開（{a,b}）。引用符の外の { が、オプションの名前を作れる（{--output=x,y}）ので止める。
//   - 1つの &（コマンドを後ろで動かす）。&& は区切りとして許す。
//   - 閉じていない引用符。
function parseCommand(command) {
  const commands = [];
  let words = [];
  // word は、いま読んでいる語。語の途中でなければ null。'' のような空の語も 1 つの語なので、
  // 文字がなくても、引用符を読んだ時点で語を始める。
  let word = null;
  const startWord = () => {
    if (word === null) word = { value: '', glob: false };
  };
  const endWord = () => {
    if (word !== null) words.push(word);
    word = null;
  };
  const endCommand = () => {
    endWord();
    if (words.length > 0) commands.push(words);
    words = [];
  };
  // quote は、いま居る引用符の種類。null（引用符の外）、"'"（単引用符）、'"'（二重引用符）、"$'"（$'…'）のいずれか。
  let quote = null;

  for (let i = 0; i < command.length; i++) {
    const c = command[i];
    const next = command[i + 1];

    if (quote === "'") {
      // 単引用符の中は、閉じる ' 以外はすべてただの文字。
      if (c === "'") quote = null;
      else word.value += c;
      continue;
    }
    if (quote === "$'") {
      // $'…' は、シェルの ANSI-C の引用。\ の書き方を展開して語に加える。閉じる ' が来たら終わる。
      if (c === '\\') {
        const e = expandAnsiCEscape(command, i + 1);
        word.value += e.text;
        i += e.length;
      } else if (c === "'") {
        quote = null;
      } else {
        word.value += c;
      }
      continue;
    }
    if (quote === '"') {
      // 二重引用符の中でも、$(…) とバッククォートは実行され、$ は展開される。
      // \ は、次が $ ` " \ のときだけ、その文字を表す。それ以外では \ もそのまま残る。
      if (c === '\\' && next !== undefined) {
        if ('$`"\\'.includes(next)) {
          word.value += next;
        } else {
          word.value += c + next;
        }
        i++;
        continue;
      }
      if (c === '`' || (c === '$' && next === '(')) {
        block('コマンドの置き換え（$(…) とバッククォート）は使えません');
      }
      if (c === '$') {
        block('変数の展開（$）は使えません');
      }
      if (c === '"') quote = null;
      else word.value += c;
      continue;
    }

    // ここから先は、引用符の外。
    if (c === ' ' || c === '\t') {
      endWord();
      continue;
    }
    if (c === '\\') {
      // \ のあとの 1 文字は、区切りなどの意味を持たない、ただの文字（\ が文末なら、\ 自身が文字）。
      startWord();
      if (next !== undefined) {
        word.value += next;
        i++;
      } else {
        word.value += c;
      }
      continue;
    }
    if (c === "'") {
      startWord();
      quote = "'";
      continue;
    }
    if (c === '"') {
      startWord();
      quote = '"';
      continue;
    }
    if (c === '$') {
      if (next === "'") {
        startWord();
        quote = "$'";
        i++;
        continue;
      }
      if (next === '(') {
        block('コマンドの置き換え（$(…) とバッククォート）は使えません');
      }
      block('変数の展開（$）は使えません');
    }
    if (c === '`') {
      block('コマンドの置き換え（$(…) とバッククォート）は使えません');
    }
    if (c === '<' && next === '(') {
      block('プロセスの置き換え（<(…)）は使えません');
    }
    if (c === '{') {
      block('ブレース展開（{…}）は使えません');
    }
    if (c === ';') {
      endCommand();
      continue;
    }
    if (c === '&') {
      if (next === '&') {
        // && は区切り。2 文字ぶん進める。
        endCommand();
        i++;
        continue;
      }
      block('& でコマンドを後ろで動かすことは使えません');
    }
    if (c === '|') {
      // || も | も区切り。|| のときは 2 文字ぶん進める。
      endCommand();
      if (next === '|') i++;
      continue;
    }
    startWord();
    if (c === '*' || c === '?' || c === '[') word.glob = true;
    word.value += c;
  }

  if (quote !== null) {
    block('引用符が閉じていません');
  }
  endCommand();
  return commands;
}

let input = '';
process.stdin.on('data', (chunk) => { input += chunk; });
process.stdin.on('end', () => {
  let command;
  try {
    command = JSON.parse(input).tool_input.command || '';
  } catch (e) {
    block('hook の入力を読めませんでした');
  }

  // 文字列でないものは、下の調べ方では中身がないように見えて通ってしまうので、ここで止める。
  if (typeof command !== 'string') block('hook の入力を読めませんでした');

  // 改行（\n と \r）は、次の行を別のコマンドとして実行させられるので、引用符の中も含めて許さない。
  if (/[\r\n]/.test(command)) {
    block('改行を含むコマンドは使えません。1行にしてください');
  }

  // ファイルへの書き出し（> と >>）は、許さない。
  if (/>/.test(command)) {
    block('書き出し（>）は使えません。読むだけのコマンドにしてください');
  }

  // 許すコマンドの一覧。git は、読むだけのサブコマンドに限る。
  // 外したもの（書き込みができるため）:
  //   git branch（-D で削除できる）、sort（-o で書き出せる）、uniq（出力先を指定できる）、
  //   node -e（任意のコードでファイルを書ける）
  // gh は、GitHub の CI の結果と記録を読む3つのコマンドだけを許す（変える操作がないため）。
  //   CI が通ったかは、相談役が loop-cli.js の github で見る。検証役は、合格の判定に使わない。
  //   gh run list / gh run view / gh pr checks。gh api は、書き込みもできるので許さない。
  // 判定は、展開したあとの語（values）に対して行う。values[0] がコマンド名、values[1] 以降が引数。
  // 名前は完全に一致したものだけを許す（^ は語の先頭、$ は語の末尾。git diff-tree や ls-x のような別の名前は通さない）。
  const isAllowed = (values) => {
    const [cmd, sub, sub2] = values;
    if (cmd === 'git') return sub !== undefined && /^(diff|log|show|status|ls-files|rev-parse|blame|grep)$/.test(sub);
    if (cmd === 'gh') {
      if (sub === 'run') return sub2 !== undefined && /^(list|view)$/.test(sub2);
      if (sub === 'pr') return sub2 !== undefined && /^checks$/.test(sub2);
      return false;
    }
    return /^(grep|ls|cat|head|tail|wc|cut|diff)$/.test(cmd);
  };

  // 許した gh のコマンドでも、読む以外の動きをするオプションは止める。
  //   --web（ブラウザを開く）、--watch（終わるまで待ち続ける）、--fail-fast（--watch と組で使う）。
  //   -w は、gh run view と gh pr checks では --web の短い形なので止める
  //   （gh run list の -w は --workflow で絞り込むだけなので、止めない）。
  // 語ごとに調べる。^ と $ は「語の先頭と末尾」の意味。
  const checkGhOptions = (values) => {
    const isWebShort = (values[1] === 'run' && values[2] === 'view') || (values[1] === 'pr' && values[2] === 'checks');
    for (const v of values.slice(1)) {
      if (/^(--web|--watch|--fail-fast)(=|$)/.test(v) || (isWebShort && v === '-w')) {
        block('gh の、読む以外の動きをするオプションは使えません（' + values.join(' ').slice(0, 60) + '）');
      }
    }
  };

  // 許した git のコマンドでも、ファイルへの書き出しや別のプログラムの起動をするオプションは止める。
  //   --out…: git diff・show・log の --output（結果をファイルに書き出す）。
  //     git は長いオプションの先頭だけの略記を受け付けるので、--out までで止める。
  //   --op…、-O: git grep の --open-files-in-pager と -O（結果を別のプログラムで開く）。
  //     -O は、-nO のように短いオプションを束ねた形にも入るので、束ねた形も止める。
  //     [A-Za-z0-9]* は「英数字が0文字以上続く」の意味で、-O の前に別の短いオプションが付いた形に当たる。
  const checkGitOptions = (values) => {
    const isGrep = values[1] === 'grep';
    for (const v of values.slice(1)) {
      if (/^--out/.test(v)) {
        block('git の --output は使えません（' + values.join(' ').slice(0, 60) + '）');
      }
      if (isGrep && /^(--op|-[A-Za-z0-9]*O)/.test(v)) {
        block('git の -O と --open-files-in-pager は使えません（' + values.join(' ').slice(0, 60) + '）');
      }
    }
  };

  // 引用符の外の区切りで分けた、ひとつひとつのコマンドが、すべて許す一覧に当たるかを確かめる。
  // cd は、作業場所の移動だけなので許す。
  const commands = parseCommand(command);
  for (const words of commands) {
    const values = words.map((w) => w.value);
    const shown = values.join(' ').slice(0, 60);

    // - で始まる語に、引用符の外のワイルドカード（* ? [）があると、ファイル名の展開でオプションの名前を作れる
    // （--outp* のような形）。展開される前の文面では見抜けないので、止める。
    for (const w of words) {
      if (w.glob && w.value.startsWith('-')) {
        block('- で始まる語にワイルドカード（* ? [）は使えません（' + shown + '）');
      }
    }

    if (values[0] === 'cd' && values.length > 1) continue;
    if (!isAllowed(values)) {
      block('読むだけのコマンドに限っています（' + shown + '）');
    }
    if (values[0] === 'gh') checkGhOptions(values);
    if (values[0] === 'git') checkGitOptions(values);
  }
  process.exit(0);
});
