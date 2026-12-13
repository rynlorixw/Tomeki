use crate::error::{Result, SourceError};
use crate::model::{IndexPayload, SignedIndex};
use base64::{engine::general_purpose::STANDARD as B64, Engine as _};
use ed25519_dalek::{Signature, Signer, SigningKey, Verifier, VerifyingKey};
use rand::rngs::OsRng;

/// Generate a fresh Ed25519 keypair, returning `(secret_key_b64, public_key_b64)`.
pub fn generate_keypair() -> (String, String) {
    let signing_key = SigningKey::generate(&mut OsRng);
    let verifying_key = signing_key.verifying_key();
    (
        B64.encode(signing_key.to_bytes()),
        B64.encode(verifying_key.to_bytes()),
    )
}

/// Sign an `IndexPayload` into a `SignedIndex` using a base64-encoded 32-byte Ed25519 secret key.
pub fn sign_index(payload: &IndexPayload, secret_key_b64: &str) -> Result<SignedIndex> {
    let sk_bytes = B64
        .decode(secret_key_b64.trim())
        .map_err(|e| SourceError::Crypto(format!("invalid secret key base64: {e}")))?;
    let sk_arr: [u8; 32] = sk_bytes
        .try_into()
        .map_err(|_| SourceError::Crypto("secret key must be 32 bytes".into()))?;
    let signing_key = SigningKey::from_bytes(&sk_arr);

    let json_bytes = serde_json::to_vec(payload)
        .map_err(|e| SourceError::Crypto(format!("failed to serialize index payload: {e}")))?;
    let data_b64 = B64.encode(&json_bytes);
    let sig: Signature = signing_key.sign(data_b64.as_bytes());

    Ok(SignedIndex {
        data: data_b64,
        sig: B64.encode(sig.to_bytes()),
    })
}

/// Verify a `SignedIndex` against a base64-encoded 32-byte Ed25519 public key and decode its payload.
pub fn verify_and_decode_index(
    signed: &SignedIndex,
    public_key_b64: &str,
) -> Result<IndexPayload> {
    let pk_bytes = B64
        .decode(public_key_b64.trim())
        .map_err(|e| SourceError::Crypto(format!("invalid public key base64: {e}")))?;
    let pk_arr: [u8; 32] = pk_bytes
        .try_into()
        .map_err(|_| SourceError::Crypto("public key must be 32 bytes".into()))?;
    let verifying_key = VerifyingKey::from_bytes(&pk_arr)
        .map_err(|e| SourceError::Crypto(format!("invalid Ed25519 public key: {e}")))?;

    let sig_bytes = B64
        .decode(signed.sig.trim())
        .map_err(|e| SourceError::Crypto(format!("invalid signature base64: {e}")))?;
    let sig_arr: [u8; 64] = sig_bytes
        .try_into()
        .map_err(|_| SourceError::Crypto("signature must be 64 bytes".into()))?;
    let signature = Signature::from_bytes(&sig_arr);

    verifying_key
        .verify(signed.data.as_bytes(), &signature)
        .map_err(|e| SourceError::Crypto(format!("signature verification failed: {e}")))?;

    let raw_json = B64
        .decode(signed.data.trim())
        .map_err(|e| SourceError::Crypto(format!("invalid payload base64: {e}")))?;
    serde_json::from_slice(&raw_json)
        .map_err(|e| SourceError::Crypto(format!("invalid index JSON payload: {e}")))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn roundtrip_sign_and_verify() {
        let (sk, pk) = generate_keypair();
        let payload = IndexPayload {
            version: 1,
            generated_at: "2026-12-05T00:00:00Z".into(),
            sources: vec![],
        };
        let signed = sign_index(&payload, &sk).unwrap();
        let decoded = verify_and_decode_index(&signed, &pk).unwrap();
        assert_eq!(decoded.version, 1);

        let mut modified = payload.clone();
        modified.version += 1;
        let mut tampered = signed.clone();
        tampered.data = B64.encode(serde_json::to_vec(&modified).unwrap());
        assert!(verify_and_decode_index(&tampered, &pk).is_err());

        let (_, other_pk) = generate_keypair();
        assert!(verify_and_decode_index(&signed, &other_pk).is_err());
        assert!(verify_and_decode_index(&signed, "").is_err());
    }

    #[test]
    fn signed_index_with_a_newer_engine_keeps_supported_sources() {
        let key = SigningKey::generate(&mut OsRng);
        let payload = serde_json::json!({
            "version": 1, "generated_at": "2026-12-05", "sources": [
                {"id":"known", "name":"Known", "lang":"en", "base_url":"https://example.org", "engine":"madara"},
                {"id":"new", "name":"New", "lang":"en", "base_url":"https://example.net", "engine":"future_engine"}
            ]
        });
        let data = B64.encode(serde_json::to_vec(&payload).unwrap());
        let sig = B64.encode(key.sign(data.as_bytes()).to_bytes());
        let index = SignedIndex { data, sig };
        let pk = B64.encode(key.verifying_key().to_bytes());
        let registry = crate::SourceRegistry::from_signed_index(&index, &pk, 30).unwrap();
        assert_eq!(registry.len(), 1);
        assert!(registry.instantiate("known").is_some());
    }

    #[test]
    fn rejects_malformed_signatures_and_signed_invalid_payloads() {
        let key = SigningKey::generate(&mut OsRng);
        let pk = B64.encode(key.verifying_key().to_bytes());
        for data in ["invalid base64".to_owned(), B64.encode(b"{}")] {
            let sig = B64.encode(key.sign(data.as_bytes()).to_bytes());
            assert!(verify_and_decode_index(&SignedIndex { data, sig }, &pk).is_err());
        }

        let data = B64.encode(br#"{"version":1,"generated_at":"today","sources":[]}"#);
        for sig in ["invalid base64".to_owned(), B64.encode([0u8; 63]), B64.encode([0u8; 64])] {
            let signed = SignedIndex { data: data.clone(), sig };
            assert!(verify_and_decode_index(&signed, &pk).is_err());
        }
    }
}
