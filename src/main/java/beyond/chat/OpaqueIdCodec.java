package beyond.chat;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.OptionalLong;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

final class OpaqueIdCodec {

	private static final String ALGORITHM = "AES/GCM/NoPadding";

	private static final int KEY_BYTES = 32;

	private static final int IV_BYTES = 12;

	private static final int TAG_BITS = 128;

	private static final int PAYLOAD_BYTES = IV_BYTES + Long.BYTES + (TAG_BITS / Byte.SIZE);

	private static final SecureRandom RANDOM = new SecureRandom();

	private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();

	private static final Base64.Decoder DECODER = Base64.getUrlDecoder();

	private OpaqueIdCodec() {
	}

	static byte[] newKey() {
		byte[] key = new byte[KEY_BYTES];
		RANDOM.nextBytes(key);
		return key;
	}

	static String encode(byte[] key, String purpose, long memberId, long conversationId, long id) {
		if (key == null || key.length != KEY_BYTES || purpose == null || purpose.isBlank() || id <= 0) {
			throw new IllegalArgumentException("불투명 ID 인코딩 인자가 올바르지 않습니다.");
		}
		byte[] iv = new byte[IV_BYTES];
		RANDOM.nextBytes(iv);
		byte[] plain = ByteBuffer.allocate(Long.BYTES).putLong(id).array();
		try {
			Cipher cipher = Cipher.getInstance(ALGORITHM);
			cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(TAG_BITS, iv));
			cipher.updateAAD(aad(purpose, memberId, conversationId));
			byte[] encrypted = cipher.doFinal(plain);
			byte[] payload = new byte[PAYLOAD_BYTES];
			System.arraycopy(iv, 0, payload, 0, IV_BYTES);
			System.arraycopy(encrypted, 0, payload, IV_BYTES, encrypted.length);
			return ENCODER.encodeToString(payload);
		}
		catch (GeneralSecurityException e) {
			throw new IllegalStateException("불투명 ID 암호화에 실패했습니다.", e);
		}
	}

	static OptionalLong decode(byte[] key, String purpose, long memberId, long conversationId, String token) {
		if (key == null || key.length != KEY_BYTES || purpose == null || purpose.isBlank() || token == null
				|| token.isBlank() || token.indexOf('=') >= 0) {
			return OptionalLong.empty();
		}
		byte[] payload;
		try {
			payload = DECODER.decode(token);
		}
		catch (IllegalArgumentException invalid) {
			return OptionalLong.empty();
		}
		if (payload.length != PAYLOAD_BYTES) {
			return OptionalLong.empty();
		}
		try {
			Cipher cipher = Cipher.getInstance(ALGORITHM);
			cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"),
					new GCMParameterSpec(TAG_BITS, payload, 0, IV_BYTES));
			cipher.updateAAD(aad(purpose, memberId, conversationId));
			byte[] plain = cipher.doFinal(payload, IV_BYTES, payload.length - IV_BYTES);
			if (plain.length != Long.BYTES) {
				return OptionalLong.empty();
			}
			long id = ByteBuffer.wrap(plain).getLong();
			return id > 0 ? OptionalLong.of(id) : OptionalLong.empty();
		}
		catch (GeneralSecurityException invalid) {
			return OptionalLong.empty();
		}
	}

	private static byte[] aad(String purpose, long memberId, long conversationId) {
		return (purpose + ":" + memberId + ":" + conversationId).getBytes(StandardCharsets.UTF_8);
	}

}
