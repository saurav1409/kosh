import { initializeApp } from 'firebase/app';
import { getAuth, GoogleAuthProvider } from 'firebase/auth';
import { getFirestore } from 'firebase/firestore';

const firebaseConfig = {
  projectId: 'moneymatetracked',
  appId: '1:93299055461:web:cea031385dc2363ad89f8c',
  storageBucket: 'moneymatetracked.firebasestorage.app',
  apiKey: 'AIzaSyB6R4hvMzVFbPVBn2wh6RwglMSFYdtpbBU',
  authDomain: 'moneymatetracked.firebaseapp.com',
  messagingSenderId: '93299055461',
  measurementId: 'G-7EZ9V83VYT',
};

export const app = initializeApp(firebaseConfig);
export const auth = getAuth(app);
export const googleProvider = new GoogleAuthProvider();
export const db = getFirestore(app);
