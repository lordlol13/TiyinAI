use crate::error::CoreError;
use p256::ecdsa::signature::{Signer, Verifier};
use p256::ecdsa::{Signature, SigningKey, VerifyingKey};
use p256::elliptic_curve::rand_core::OsRng;
use p256::pkcs8::{DecodePublicKey, EncodePublicKey};
use p256::PublicKey;
use subtle::ConstantTimeEq;

pub const P256_SPKI_PREFIX: [u8; 27] = [
    0x30, 0x59, 0x30, 0x13, 0x06, 0x07, 0x2A, 0x86, 0x48, 0xCE, 0x3D, 0x02, 0x01, 0x06, 0x08,
    0x2A, 0x86, 0x48, 0xCE, 0x3D, 0x03, 0x01, 0x07, 0x03, 0x42, 0x00, 0x04,
];

pub fn parse_p256_public_key_der(der_or_sec1: &[u8]) -> Result<VerifyingKey, CoreError> {
    if der_or_sec1.len() == 65 && der_or_sec1[0] == 0x04 {
        VerifyingKey::from_sec1_bytes(der_or_sec1).map_err(|_| CoreError::AuthProofInvalid)
    } else if der_or_sec1.len() == 91
        && bool::from(der_or_sec1[..P256_SPKI_PREFIX.len()].ct_eq(&P256_SPKI_PREFIX))
    {
        VerifyingKey::from_public_key_der(der_or_sec1).map_err(|_| CoreError::AuthProofInvalid)
    } else {
        Err(CoreError::AuthProofInvalid)
    }
}

pub fn parse_p256_signature(sig_bytes: &[u8]) -> Result<Signature, CoreError> {
    if sig_bytes.len() == 64 {
        Signature::from_slice(sig_bytes).map_err(|_| CoreError::AuthProofInvalid)
    } else {
        Signature::from_der(sig_bytes).map_err(|_| CoreError::AuthProofInvalid)
    }
}

pub fn verify_p256_sha256(
    pubkey_der: &[u8],
    message: &[u8],
    signature_bytes: &[u8],
) -> Result<(), CoreError> {
    let verifying_key = parse_p256_public_key_der(pubkey_der)?;
    let signature = parse_p256_signature(signature_bytes)?;
    let normalized = signature.normalize_s().unwrap_or(signature);
    verifying_key
        .verify(message, &normalized)
        .map_err(|_| CoreError::AuthProofInvalid)
}

pub fn derive_spki_for_secret(secret_scalar_be: &[u8; 32]) -> Result<Vec<u8>, CoreError> {
    let signing_key =
        SigningKey::from_slice(secret_scalar_be).map_err(|_| CoreError::AuthProofInvalid)?;
    let spki = PublicKey::from(signing_key.verifying_key())
        .to_public_key_der()
        .map_err(|_| CoreError::AuthProofInvalid)?;
    Ok(spki.as_bytes().to_vec())
}

pub fn sign_p256_sha256_der(
    secret_scalar_be: &[u8; 32],
    message: &[u8],
) -> Result<Vec<u8>, CoreError> {
    let signing_key =
        SigningKey::from_slice(secret_scalar_be).map_err(|_| CoreError::AuthProofInvalid)?;
    let sig: Signature = signing_key.sign(message);
    Ok(sig.to_der().as_bytes().to_vec())
}

pub struct EphemeralP256Key {
    signing_key: SigningKey,
    spki_der: Vec<u8>,
}

impl EphemeralP256Key {
    /// Generates a fresh ephemeral ECDSA P-256 keypair using the OS CSPRNG.
    pub fn generate() -> Self {
        let signing_key = SigningKey::random(&mut OsRng);
        let spki_der = PublicKey::from(signing_key.verifying_key())
            .to_public_key_der()
            .expect("valid P-256 public key DER")
            .as_bytes()
            .to_vec();
        Self {
            signing_key,
            spki_der,
        }
    }

    pub fn spki_der(&self) -> &[u8] {
        &self.spki_der
    }

    pub fn sign_der(&self, message: &[u8]) -> Vec<u8> {
        let sig: Signature = self.signing_key.sign(message);
        sig.to_der().as_bytes().to_vec()
    }
}

pub fn derive_spki_and_sign_for_test(
    secret_scalar_be: &[u8; 32],
    message: &[u8],
) -> (Vec<u8>, Vec<u8>) {
    let spki = derive_spki_for_secret(secret_scalar_be).expect("valid P-256 test secret scalar");
    let der_sig =
        sign_p256_sha256_der(secret_scalar_be, message).expect("valid P-256 test signing");
    (spki, der_sig)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn test_spki_and_sec1_and_raw_signature_verification() {
        let key = EphemeralP256Key::generate();
        let msg = b"argon-tx-payload-hash-test";
        let spki_der = key.spki_der().to_vec();
        let sig_der = key.sign_der(msg);

        assert_eq!(spki_der.len(), 91);
        assert!(spki_der.starts_with(&P256_SPKI_PREFIX));
        assert!(verify_p256_sha256(&spki_der, msg, &sig_der).is_ok());

        let sec1_pub = &spki_der[26..91];
        assert_eq!(sec1_pub.len(), 65);
        assert_eq!(sec1_pub[0], 0x04);
        let parsed_sig = parse_p256_signature(&sig_der).unwrap();
        let raw_sig = parsed_sig.to_bytes();
        assert_eq!(raw_sig.len(), 64);
        assert!(verify_p256_sha256(sec1_pub, msg, raw_sig.as_slice()).is_ok());

        assert!(verify_p256_sha256(&spki_der, b"tampered", &sig_der).is_err());
    }

    #[test]
    fn test_accepts_android_keystore_high_s_signature() {
        let key = EphemeralP256Key::generate();
        let msg = b"android-keystore-high-s-compat";
        let spki_der = key.spki_der().to_vec();
        let sig_der = key.sign_der(msg);

        let sig = parse_p256_signature(&sig_der).unwrap();
        let (r, s) = sig.split_scalars();
        let neg_s = -(*s);
        let twin_sig = Signature::from_scalars(*r, neg_s).unwrap();
        let twin_der = twin_sig.to_der();

        assert!(verify_p256_sha256(&spki_der, msg, &sig_der).is_ok());
        assert!(verify_p256_sha256(&spki_der, msg, twin_der.as_bytes()).is_ok());
    }

    #[test]
    fn test_rejects_non_canonical_der_leading_zeros_and_trailing_garbage() {
        let key = EphemeralP256Key::generate();
        let msg = b"strict-der-check";
        let spki_der = key.spki_der().to_vec();
        let sig_der = key.sign_der(msg);

        let mut with_trailing = sig_der.clone();
        with_trailing.push(0x00);
        assert!(verify_p256_sha256(&spki_der, msg, &with_trailing).is_err());

        assert_eq!(sig_der[0], 0x30);
        assert_eq!(sig_der[2], 0x02);
        let r_len = sig_der[3] as usize;
        let mut bad_der = Vec::with_capacity(sig_der.len() + 1);
        bad_der.push(0x30);
        bad_der.push(sig_der[1] + 1);
        bad_der.push(0x02);
        bad_der.push((r_len + 1) as u8);
        bad_der.push(0x00);
        bad_der.extend_from_slice(&sig_der[4..]);
        assert!(parse_p256_signature(&bad_der).is_err());
        assert!(verify_p256_sha256(&spki_der, msg, &bad_der).is_err());
    }
}
