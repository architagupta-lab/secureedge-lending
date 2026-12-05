package in.secureedge.lending.platform.common.util;

import in.secureedge.lending.platform.common.config.CryptoProperties;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Locale;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * AES-256-GCM encryption for PII columns (PAN, mobile, account numbers) plus a keyed HMAC-SHA256
 * hash for exact-match search without decrypting (Blueprint 8.4).
 *
 * <p>Stored format: Base64(12-byte IV || ciphertext+tag).
 */
@Component
@EnableConfigurationProperties(CryptoProperties.class)
public class PiiCrypto {

    private static final int IV_LEN = 12;
    private static final int TAG_BITS = 128;
    private final SecretKeySpec encKey;
    private final SecretKeySpec macKey;
    private final SecureRandom random = new SecureRandom();

    public PiiCrypto(CryptoProperties props) {
        byte[] enc = Base64.getDecoder().decode(props.piiKey());
        byte[] mac = Base64.getDecoder().decode(props.hashKey());
        if (enc.length != 32 || mac.length < 32) {
            throw new IllegalStateException("secureedge.crypto keys must be Base64 of 32 bytes");
        }
        this.encKey = new SecretKeySpec(enc, "AES");
        this.macKey = new SecretKeySpec(mac, "HmacSHA256");
    }

    public String encrypt(String plain) {
        if (plain == null) {
            return null;
        }
        try {
            byte[] iv = new byte[IV_LEN];
            random.nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, encKey, new GCMParameterSpec(TAG_BITS, iv));
            byte[] ct = cipher.doFinal(plain.getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(ByteBuffer.allocate(IV_LEN + ct.length).put(iv).put(ct).array());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("PII encryption failed", e);
        }
    }

    public String decrypt(String stored) {
        if (stored == null) {
            return null;
        }
        try {
            byte[] all = Base64.getDecoder().decode(stored);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, encKey, new GCMParameterSpec(TAG_BITS, all, 0, IV_LEN));
            return new String(cipher.doFinal(all, IV_LEN, all.length - IV_LEN), StandardCharsets.UTF_8);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("PII decryption failed", e);
        }
    }

    /** Encrypts binary content (document files). Output: 12-byte IV || ciphertext+tag. */
    public byte[] encryptBytes(byte[] plain) {
        try {
            byte[] iv = new byte[IV_LEN];
            random.nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, encKey, new GCMParameterSpec(TAG_BITS, iv));
            byte[] ct = cipher.doFinal(plain);
            return ByteBuffer.allocate(IV_LEN + ct.length).put(iv).put(ct).array();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("File encryption failed", e);
        }
    }

    /** Decrypts {@link #encryptBytes} output; fails if the content was tampered with (GCM tag). */
    public byte[] decryptBytes(byte[] stored) {
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, encKey, new GCMParameterSpec(TAG_BITS, stored, 0, IV_LEN));
            return cipher.doFinal(stored, IV_LEN, stored.length - IV_LEN);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("File decryption failed (wrong key or tampered file)", e);
        }
    }

    /** Deterministic keyed hash for search. Input is trimmed and upper-cased first. */
    public String hash(String value) {
        if (value == null) {
            return null;
        }
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(macKey);
            return HexFormat.of().formatHex(
                    mac.doFinal(value.trim().toUpperCase(Locale.ROOT).getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("PII hashing failed", e);
        }
    }
}
