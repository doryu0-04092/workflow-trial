/*
 * 役割: 層の決まりのテスト(テスト計画書の T-2)。
 * 存在理由: 呼ぶ向き(コントローラー → サービス → リポジトリの一方向)が崩れたら、CI で失敗にするため。
 */
package com.example.expense.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.Architectures.layeredArchitecture;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

import com.example.expense.ExpenseApplication;
import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

/** 本番のコード(テストは除く)の、層どうしの呼び方を確かめる。 */
// @AnalyzeClasses は調べるクラスの範囲の指定。@ArchTest を付けた値(決まり)を、1つずつテストとして動かす
@AnalyzeClasses(packages = "com.example.expense", importOptions = ImportOption.DoNotIncludeTests.class)
class LayerDependencyTest {

    /**
     * 置き場所ごとに、呼んでよい先だけを許す(処理の設計書の「プログラムの分け方」)。
     * 呼ぶ向きは、コントローラー → サービス → リポジトリ の一方向になる。
     */
    @ArchTest
    static final ArchRule LAYERS_ARE_CALLED_IN_ONE_DIRECTION = layeredArchitecture()
            // 下で定義した置き場所どうしの依存だけを調べる(起動のクラスは数えない)
            .consideringOnlyDependenciesInLayers()
            // 実装がない層は調べない(テストを行わない)のが、正式な形(テスト計画書の K-4)。
            // 置き場所の名前を間違えて、層ができたのに調べないまま通ることは、
            // 下の CLASSES_ARE_IN_DECIDED_PACKAGES で防ぐ
            .withOptionalLayers(true)
            .layer("Controller").definedBy("com.example.expense.controller..")
            .layer("Service").definedBy("com.example.expense.service..")
            .layer("Repository").definedBy("com.example.expense.repository..")
            .layer("Entity").definedBy("com.example.expense.entity..")
            .layer("Dto").definedBy("com.example.expense.dto..")
            .layer("Domain").definedBy("com.example.expense.domain..")
            .layer("Security").definedBy("com.example.expense.security..")
            .layer("Web").definedBy("com.example.expense.web..")
            .layer("Password").definedBy("com.example.expense.password..")
            .layer("Log").definedBy("com.example.expense.log..")
            .layer("Startup").definedBy("com.example.expense.startup..")
            .layer("Mail").definedBy("com.example.expense.mail..")
            .whereLayer("Controller").mayOnlyAccessLayers("Service", "Dto", "Domain", "Log")
            .whereLayer("Service")
            .mayOnlyAccessLayers("Repository", "Entity", "Dto", "Domain", "Mail", "Password", "Log")
            .whereLayer("Repository").mayOnlyAccessLayers("Entity")
            .whereLayer("Entity").mayNotAccessAnyLayer()
            .whereLayer("Dto").mayOnlyAccessLayers("Domain")
            .whereLayer("Domain").mayNotAccessAnyLayer()
            .whereLayer("Security").mayOnlyAccessLayers("Web", "Password", "Log", "Dto", "Domain")
            .whereLayer("Web").mayOnlyAccessLayers("Log", "Dto")
            .whereLayer("Password").mayOnlyAccessLayers("Domain")
            .whereLayer("Log").mayOnlyAccessLayers("Domain")
            .whereLayer("Startup").mayOnlyAccessLayers("Service")
            .whereLayer("Mail").mayNotAccessAnyLayer();

    /**
     * フォルダ(com.example.expense の直下)どうしの呼び出しが、輪にならないことを確かめる。
     * 上の表を書き換えたときに、互いに呼び合う向きが許されてしまっても気づけるようにする。
     */
    // (*) はフォルダの名前に当たる部分で、同じフォルダのクラスをひとまとまりとして扱う
    @ArchTest
    static final ArchRule FOLDERS_HAVE_NO_CYCLE =
            slices().matching("com.example.expense.(*)..").should().beFreeOfCycles();

    /**
     * 本番のクラスは、決めた置き場所にだけ置く(例外は起動のクラス)。
     * ほかの場所に置くと上の層の決まりが調べないので、置いた時点で失敗にする。
     */
    // 「すべてのクラスは、どれかに当てはまる」の形にして、調べる対象が空にならないようにしている
    @ArchTest
    static final ArchRule CLASSES_ARE_IN_DECIDED_PACKAGES = classes()
            .should().resideInAnyPackage(
                    "com.example.expense.controller..",
                    "com.example.expense.service..",
                    "com.example.expense.repository..",
                    "com.example.expense.entity..",
                    "com.example.expense.dto..",
                    "com.example.expense.domain..",
                    "com.example.expense.security..",
                    "com.example.expense.web..",
                    "com.example.expense.password..",
                    "com.example.expense.log..",
                    "com.example.expense.startup..",
                    "com.example.expense.mail..")
            .orShould().be(ExpenseApplication.class);

    /**
     * サービスのほかの置き場所(ジョブの入口、起動のときの登録など)からも、リポジトリを直接呼ばせない。
     * 上の決まりは層どうししか見ないので、その抜けをふさぐ。
     */
    @ArchTest
    static final ArchRule ONLY_SERVICES_USE_REPOSITORIES = noClasses()
            .that().resideOutsideOfPackages(
                    "com.example.expense.service..", "com.example.expense.repository..")
            .should().dependOnClassesThat().resideInAPackage("com.example.expense.repository..");

    /** サービスは、メール送信のインターフェースと受け渡す値だけを使い、送る部品そのものは使わない。 */
    @ArchTest
    static final ArchRule SERVICES_USE_ONLY_THE_MAIL_CONTRACT = noClasses()
            .that().resideInAPackage("com.example.expense.service..")
            .should().dependOnClassesThat(mailImplementations());

    /** Resend の部品(com.resend)を使えるのは、mail だけ。 */
    @ArchTest
    static final ArchRule ONLY_MAIL_USES_RESEND = noClasses()
            .that().resideOutsideOfPackage("com.example.expense.mail..")
            .should().dependOnClassesThat().resideInAPackage("com.resend..");

    /** mail のうち、インターフェース(MailSender)と受け渡す値(Mail、SendResult)でないもの。 */
    private static DescribedPredicate<JavaClass> mailImplementations() {
        // DescribedPredicate は「条件と、その説明」の組。test がその条件
        return new DescribedPredicate<>("mail のインターフェースと受け渡す値でないもの") {
            @Override
            public boolean test(JavaClass type) {
                return type.getPackageName().startsWith("com.example.expense.mail")
                        && !java.util.Set.of("MailSender", "Mail", "SendResult").contains(type.getSimpleName());
            }
        };
    }
}
