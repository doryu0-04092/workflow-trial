-- 役割: 申請の表に、申請した日時の列を足す(テーブル定義書の applications)。
-- 空を許し、初めの値(DEFAULT)は付けない。前の版のアプリは、この列を指定せずに行を入れるので、
-- 必須にすると、前の版に戻したときに申請が失敗する。
-- 前からある行は、正しい日時が分からないので、空のままにする。
ALTER TABLE applications ADD COLUMN applied_at TIMESTAMP WITH TIME ZONE;
