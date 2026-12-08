/** @type {import('tailwindcss').Config} */
export default {
  content: ['./index.html', './src/**/*.{js,ts,jsx,tsx}'],
  theme: {
    extend: {
      colors: {
        void: '#06030D',
        glass: '#140D26',
        violetGlow: '#7C3AED',
        violetBright: '#A855F7',
      },
      animation: {
        shimmer: 'shimmer 2.8s linear infinite',
      },
      keyframes: {
        shimmer: {
          '0%': { transform: 'translateX(-120%)' },
          '100%': { transform: 'translateX(220%)' },
        },
      },
    },
  },
  plugins: [],
};
