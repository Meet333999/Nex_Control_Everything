import { createVerify, randomBytes } from 'node:crypto';

export function generateChallengeNonce(bytes = 32): string {
  return randomBytes(bytes).toString('base64');
}

export function verifyEcdsaSpkiSignature(
  publicKeySpkiB64: string,
  nonceB64: string,
  signatureB64: string
): boolean {
  try {
    const spkiDer = Buffer.from(publicKeySpkiB64, 'base64');
    const nonce = Buffer.from(nonceB64, 'base64');
    const signature = Buffer.from(signatureB64, 'base64');

    const verifier = createVerify('SHA256');
    verifier.update(nonce);
    verifier.end();

    return verifier.verify(
      { key: spkiDer, format: 'der', type: 'spki' },
      signature
    );
  } catch {
    return false;
  }
}
