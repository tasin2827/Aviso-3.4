// Aviso Pro Chrome / Kiwi MV3 Extension Configuration
// Replace the placeholders below with your Firebase Web API Key and Project ID
// (Must match your Firebase Hosting Portal in src/firebaseConfig.ts).

(function initAvisoExtensionConfig(globalScope) {
  const FIREBASE_API_KEY = 'YOUR_FIREBASE_WEB_API_KEY';
  const FIREBASE_PROJECT_ID = 'YOUR_FIREBASE_PROJECT_ID';

  globalScope.AVISO_EXT_CONFIG = {
    FIREBASE_API_KEY: FIREBASE_API_KEY,
    FIREBASE_PROJECT_ID: FIREBASE_PROJECT_ID,
    AUTH_SIGN_IN_URL:
      'https://identitytoolkit.googleapis.com/v1/accounts:signInWithPassword?key=' +
      encodeURIComponent(FIREBASE_API_KEY),
    AUTH_SIGN_UP_URL:
      'https://identitytoolkit.googleapis.com/v1/accounts:signUp?key=' +
      encodeURIComponent(FIREBASE_API_KEY),
    AUTH_SEND_OOB_URL:
      'https://identitytoolkit.googleapis.com/v1/accounts:sendOobCode?key=' +
      encodeURIComponent(FIREBASE_API_KEY),
    AUTH_TOKEN_REFRESH_URL:
      'https://securetoken.googleapis.com/v1/token?key=' +
      encodeURIComponent(FIREBASE_API_KEY),
    FIRESTORE_BASE_URL:
      'https://firestore.googleapis.com/v1/projects/' +
      encodeURIComponent(FIREBASE_PROJECT_ID) +
      '/databases/(default)/documents',
    FIRESTORE_COMMIT_URL:
      'https://firestore.googleapis.com/v1/projects/' +
      encodeURIComponent(FIREBASE_PROJECT_ID) +
      '/databases/(default)/documents:commit',
    FIRESTORE_QUERY_URL:
      'https://firestore.googleapis.com/v1/projects/' +
      encodeURIComponent(FIREBASE_PROJECT_ID) +
      '/databases/(default)/documents:runQuery',
    PORTAL_TRIAL_URL: 'https://t.me/autoearn25',
    AVISO_YOUTUBE_URL: 'https://aviso.bz/tasks-youtube',
    AVISO_SURF_URL: 'https://aviso.bz/tasks-surf',
    NORDVPN_COUNTRIES_URL: 'https://api.nordvpn.com/v1/servers/countries',
    NORDVPN_RECOMMEND_URL:
      'https://api.nordvpn.com/v1/servers/recommendations?filters[servers_technologies][identifier]=proxy_ssl&limit=1',
    TRIAL_HOURS: 4,
    PORTAL_DEFAULTS: {
      nagadNumber: '01905424467',
      bkashNumber: '01586121973',
      binancePayId: '919132377',
      usdRate: 125,
    },
    isConfigured: function () {
      return (
        Boolean(this.FIREBASE_API_KEY) &&
        this.FIREBASE_API_KEY.indexOf('YOUR_') !== 0 &&
        Boolean(this.FIREBASE_PROJECT_ID) &&
        this.FIREBASE_PROJECT_ID.indexOf('YOUR_') !== 0
      );
    },
  };
})(typeof self !== 'undefined' ? self : window);
