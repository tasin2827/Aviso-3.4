export type PaymentMethod = 'Nagad' | 'bKash' | 'Binance';

export type PaymentStatus = 'pending' | 'approved' | 'rejected';

export interface UserProfile {
  uid: string;
  email: string;
  name?: string;
  boundDeviceId: string;
  activeDeviceId: string;
  activeSessionToken: string;
  planType: string;
  expiresAtMs: number | null;
  hasUsedTrial: boolean;
  lastApprovedRequestId?: string;
  activatedCode?: string;
  createdAtMs: number | null;
}

export interface SubscriptionPackage {
  id: string;
  packageType: string;
  name: string;
  description: string;
  priceBdt: number;
  priceUsd: number;
  usdCents: number;
  durationDays: number;
  durationLabel: string;
  features: string[];
  active: boolean;
  sortOrder: number;
}

export interface PackagesState {
  items: SubscriptionPackage[];
  nagadNumber: string;
  bkashNumber: string;
  binancePayId: string;
  usdRate: number;
  isLiveSynced: boolean;
  sourceName: string;
}

export interface PaymentRequestRecord {
  id: string;
  uid: string;
  userEmail: string;
  packageType: string;
  amountBdt: number;
  amountUsd: number;
  amountCents: number;
  durationDays: number;
  paymentMethod: PaymentMethod | string;
  senderNumber?: string;
  trxId?: string;
  binanceReceiverId?: string;
  senderBinanceId?: string;
  status: PaymentStatus;
  rejectReason?: string;
  expiresAtMs: number | null;
  createdAtMs: number | null;
}
