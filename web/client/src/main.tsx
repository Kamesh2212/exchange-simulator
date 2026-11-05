import { StrictMode } from 'react';
import { createRoot } from 'react-dom/client';
import { BrowserRouter, Navigate, Route, Routes } from 'react-router-dom';
import './index.css';
import { AuthProvider, useAuth } from './lib/auth';
import { Layout } from './components/Layout';
import { Login } from './pages/Login';
import { Trade } from './pages/Trade';
import { Portfolio } from './pages/Portfolio';
import { Leaderboard } from './pages/Leaderboard';
import { Market } from './pages/Market';
import { Backtests } from './pages/Backtests';

function App() {
  const { user, loading } = useAuth();
  if (loading) return null;
  if (!user) return <Login />;
  return (
    <Routes>
      <Route element={<Layout />}>
        <Route index element={<Trade />} />
        <Route path="portfolio" element={<Portfolio />} />
        <Route path="backtests" element={<Backtests />} />
        <Route path="leaderboard" element={<Leaderboard />} />
        <Route path="market" element={<Market />} />
        <Route path="*" element={<Navigate to="/" replace />} />
      </Route>
    </Routes>
  );
}

createRoot(document.getElementById('root')!).render(
  <StrictMode>
    <BrowserRouter>
      <AuthProvider>
        <App />
      </AuthProvider>
    </BrowserRouter>
  </StrictMode>,
);
