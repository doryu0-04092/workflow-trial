/*
 * 役割: ログインの状態に保存する2つの形で、共通の決まりをまとめる。
 * 存在理由: 「項目が決めたとおりにそろっていて、型が合う」ことの確かめを、2つの形で同じにするため。
 */
package com.example.expense.security;

import java.util.Optional;
import java.util.Set;
import tools.jackson.databind.JsonNode;

/** 保存の形の共通の決まり。 */
final class StoredValues {

    /** 種類の印の項目の名前。 */
    static final String KIND = "kind";

    /** 静的メソッドだけのクラスなので、外から作らせない。 */
    private StoredValues() {
    }

    /** 項目の組で、項目の名前が、過不足なく決めたとおりなら真。 */
    static boolean hasExactly(JsonNode node, Set<String> names) {
        return node.isObject() && Set.copyOf(node.propertyNames()).equals(names);
    }

    /** 文字の項目の値。文字でなければ空(数などを文字に読み替えない)。 */
    static Optional<String> text(JsonNode node) {
        return node.isString() ? Optional.of(node.stringValue()) : Optional.empty();
    }
}
