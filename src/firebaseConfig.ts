import { initializeApp, getApps, type FirebaseApp } from 'firebase/app';
import { getAuth, type Auth } from 'firebase/auth';
import { getFirestore, type Firestore } from 'firebase/firestore';

/**
 * Firebase Web App Configuration for Aviso Pro.
 * Replace the placeholder values below with your Firebase Project's Web App credentials
 * (Firebase Console -> Project Settings -> Your apps -> Web app),
 * or define VITE_FIREBASE_* environment variables in your Vite `.env` file.
 */
export const firebaseConfig = {
  apiKey: import.meta.env.VITE_FIREBASE_API_KEY || 'AIzaSyClG3yK76p6CfYH254sQ7w3qZZ1bb9-SjI',
  authDomain: import.meta.env.VITE_FIREBASE_AUTH_DOMAIN || 'aviso-pro.firebaseapp.com',
  projectId: import.meta.env.VITE_FIREBASE_PROJECT_ID || 'aviso-pro',
  storageBucket: import.meta.env.VITE_FIREBASE_STORAGE_BUCKET || 'aviso-pro.firebasestorage.app',
  messagingSenderId: import.meta.env.VITE_FIREBASE_MESSAGING_SENDER_ID || '492602571882',
  appId: import.meta.env.VITE_FIREBASE_APP_ID || '1:492602571882:web:9879e9b8e123ad207a5e13',
};

export function isFirebaseConfigured(): boolean {
  return (
    Boolean(firebaseConfig.apiKey) &&
    !firebaseConfig.apiKey.startsWith('YOUR_') &&
    Boolean(firebaseConfig.projectId) &&
    !firebaseConfig.projectId.startsWith('YOUR_')
  );
}

export const PORTAL_DEFAULTS = {
  nagadNumber: '01905424467',
  bkashNumber: '01586121973',
  binancePayId: '919132377',
  usdRate: 125,
  telegramTrialUrl: 'https://t.me/autoearn25',
  trialDurationHours: 4,
};

let app: FirebaseApp | null = null;
let auth: Auth | null = null;
let db: Firestore | null = null;

if (typeof window !== 'undefined') {
  try {
    app = getApps().length > 0 ? getApps()[0] : initializeApp(firebaseConfig);
    auth = getAuth(app);
    db = getFirestore(app);
  } catch (err) {
    console.warn('Firebase initialization pending valid configuration:', err);
  }
}

export { app, auth, db };
