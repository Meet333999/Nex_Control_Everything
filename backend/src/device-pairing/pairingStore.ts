import { randomInt } from 'node:crypto';

export interface PairingOffer {
  code: string;
  hostId: string;
  hostName: string;
  certFingerprint: string;
  expiresAtMs: number;
}

export class PairingRendezvousStore {
  private readonly offers = new Map<string, PairingOffer>();

  constructor(private readonly ttlSeconds: number = 120) {}

  createOffer(hostId: string, hostName: string, certFingerprint: string): PairingOffer {
    this.purgeExpired();
    let code: string;
    do {
      code = String(randomInt(100000, 999999));
    } while (this.offers.has(code));

    const offer: PairingOffer = {
      code,
      hostId,
      hostName,
      certFingerprint,
      expiresAtMs: Date.now() + this.ttlSeconds * 1000
    };
    this.offers.set(code, offer);
    return offer;
  }

  consumeOffer(code: string): PairingOffer | null {
    this.purgeExpired();
    const found = this.offers.get(code.trim());
    if (!found) return null;
    this.offers.delete(code.trim());
    if (Date.now() > found.expiresAtMs) return null;
    return found;
  }

  private purgeExpired(): void {
    const now = Date.now();
    for (const [k, v] of this.offers.entries()) {
      if (v.expiresAtMs < now) this.offers.delete(k);
    }
  }
}
