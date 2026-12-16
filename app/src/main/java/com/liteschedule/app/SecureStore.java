package com.liteschedule.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import java.security.KeyStore;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * 敏感串（教务密码）的本地加密存储。
 *
 * 密钥由 Android Keystore 生成并保管，private key 永远不出 TEE/StrongBox，
 * 应用只能「请求它加解密」，自己拿不到密钥本体。所以即使有人拿到
 * SharedPreferences 文件，拷到别的机器上（甚至同一台机器的别的应用）也解不开。
 * 卸载 App 时 Keystore 别名一并删除，密码跟着消失。
 */
public class SecureStore {

    private static final String KEY_ALIAS = "kcb_secure_v1";
    private static final String SP_NAME = "kcb_secure";

    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences(SP_NAME, Context.MODE_PRIVATE);
    }

    private static SecretKey key() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        if (ks.containsAlias(KEY_ALIAS)) {
            KeyStore.Entry e = ks.getEntry(KEY_ALIAS, null);
            if (e instanceof KeyStore.SecretKeyEntry) {
                return ((KeyStore.SecretKeyEntry) e).getSecretKey();
            }
        }
        KeyGenerator kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        kg.init(new KeyGenParameterSpec.Builder(KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build());
        return kg.generateKey();
    }

    /** 存；value 为空则删除该键 */
    public static void put(Context c, String name, String value) {
        if (c == null) return;
        try {
            if (value == null || value.length() == 0) {
                sp(c).edit().remove(name).apply();
                return;
            }
            Cipher ci = Cipher.getInstance("AES/GCM/NoPadding");
            ci.init(Cipher.ENCRYPT_MODE, key());
            byte[] iv = ci.getIV();
            byte[] ct = ci.doFinal(value.getBytes("UTF-8"));
            String s = Base64.encodeToString(iv, Base64.NO_WRAP) + "."
                    + Base64.encodeToString(ct, Base64.NO_WRAP);
            sp(c).edit().putString(name, s).apply();
        } catch (Throwable t) {
            // 这台机器的 Keystore 不可用：宁可不存，也不明文落盘
            sp(c).edit().remove(name).apply();
        }
    }

    /** 取；没有或解不开都返回空串 */
    public static String get(Context c, String name) {
        if (c == null) return "";
        String s = sp(c).getString(name, null);
        if (s == null || s.length() == 0) return "";
        int dot = s.indexOf('.');
        if (dot <= 0) return "";
        try {
            byte[] iv = Base64.decode(s.substring(0, dot), Base64.NO_WRAP);
            byte[] ct = Base64.decode(s.substring(dot + 1), Base64.NO_WRAP);
            Cipher ci = Cipher.getInstance("AES/GCM/NoPadding");
            ci.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, iv));
            return new String(ci.doFinal(ct), "UTF-8");
        } catch (Throwable t) {
            return "";
        }
    }

    public static void clear(Context c, String name) {
        if (c == null) return;
        sp(c).edit().remove(name).apply();
    }

    public static boolean has(Context c, String name) {
        return get(c, name).length() > 0;
    }

    /**
     * 清掉所有加密存的东西，连 Keystore 里的密钥一起删。
     * 删了密钥之后，即使别处还残留着密文也永远解不开了。
     */
    public static void wipe(Context c) {
        try {
            if (c != null) sp(c).edit().clear().commit();
        } catch (Throwable t) {
            /* 忽略 */
        }
        try {
            KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
            ks.load(null);
            if (ks.containsAlias(KEY_ALIAS)) ks.deleteEntry(KEY_ALIAS);
        } catch (Throwable t) {
            /* 忽略 */
        }
    }
}
