package com.netakiryosuke.productmaster.application.port;

import javax.crypto.SecretKey;

/**
 * 個別更新のHMAC専用鍵をDB外の管理境界から取得する。
 * 鍵版に対応する鍵が不在なら代替鍵を返さない。
 */
public interface MutationDigestKeys {
    String currentKeyVersion();

    SecretKey keyFor(String keyVersion);
}
