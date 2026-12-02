import { useState, type FormEvent } from 'react';
import { Navigate, useLocation } from 'react-router-dom';
import { Alert, Box, Button, CircularProgress, Paper, Stack, TextField, Typography } from '@mui/material';
import { ApiError } from '../api/errors';
import { useAuth } from '../auth/AuthContext';
import { CheckIcon } from '../components/icons';
import { ACCENT, ACCENT_DARK } from '../theme';

/** What the product does, in three plain facts (shown beside the login form on a wide screen). */
const PROMISES = ['Report a problem in under a minute', 'The right team is picked for you', 'Major incidents get a commander and a live timeline'];

/** The only page that needs no login. After a successful login the user goes to the page they wanted, or Home. */
export function LoginPage() {
  const { user, notice, login } = useAuth();
  const location = useLocation();
  const [username, setUsername] = useState('');
  const [password, setPassword] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<ApiError | Error | null>(null);

  if (user) {
    const from = (location.state as { from?: string } | null)?.from;
    return <Navigate to={from && from !== '/login' ? from : '/'} replace />;
  }

  const submit = async (event: FormEvent) => {
    event.preventDefault();
    setBusy(true);
    setError(null);
    try {
      await login(username.trim(), password);
    } catch (e) {
      setError(e instanceof Error ? e : new Error('Login failed'));
    } finally {
      setBusy(false);
    }
  };

  const unavailable = error instanceof ApiError && error.isUnavailable;

  return (
    <Box component="main" sx={{ minHeight: '100vh', display: 'grid', gridTemplateColumns: { xs: '1fr', md: '1.1fr 1fr' } }}>
      {/* Left: what this is. Hidden on a phone, where the form alone is shown. */}
      <Box sx={{ display: { xs: 'none', md: 'flex' }, flexDirection: 'column', justifyContent: 'space-between', gap: 6, p: 8, bgcolor: ACCENT_DARK, color: '#fff' }}>
        <Box sx={{ display: 'flex', alignItems: 'center', gap: 1.5 }}>
          <Box aria-hidden sx={{ width: 32, height: 32, borderRadius: '50%', border: '3px solid #fff', display: 'flex', alignItems: 'center', justifyContent: 'center' }}>
            <Box sx={{ width: 8, height: 8, borderRadius: '50%', bgcolor: '#fff' }} />
          </Box>
          <Typography sx={{ fontWeight: 600, fontSize: 17 }}>Incident Command Center</Typography>
        </Box>
        <Box sx={{ maxWidth: 520 }}>
          <Typography variant="h3" component="h2" sx={{ fontSize: '2.5rem', lineHeight: 1.15, mb: 4 }}>
            Report, assign and resolve IT incidents in one place.
          </Typography>
          <Stack spacing={2}>
            {PROMISES.map((text) => (
              <Stack key={text} direction="row" spacing={1.5} sx={{ alignItems: 'center' }}>
                <Box sx={{ width: 28, height: 28, borderRadius: '50%', bgcolor: ACCENT, display: 'inline-flex', alignItems: 'center', justifyContent: 'center', flexShrink: 0 }}>
                  <CheckIcon size={16} />
                </Box>
                <Typography>{text}</Typography>
              </Stack>
            ))}
          </Stack>
        </Box>
        <Typography variant="body2" sx={{ color: 'rgba(255,255,255,0.78)' }}>
          Incidents, major incidents and problems, kept in step with ServiceNow.
        </Typography>
      </Box>

      {/* Right: the form. */}
      <Box sx={{ display: 'flex', alignItems: 'center', justifyContent: 'center', p: 3 }}>
        <Paper component="form" onSubmit={submit} sx={{ p: 4, width: '100%', maxWidth: 400 }}>
          <Stack spacing={2.5}>
            <Box>
              <Typography variant="h5" component="h1" gutterBottom>
                Incident Command Center
              </Typography>
              <Typography color="text.secondary">Log in to continue</Typography>
            </Box>

            {notice && <Alert severity="info">{notice}</Alert>}
            {error && (
              <Alert severity={unavailable ? 'warning' : 'error'}>
                {error.message}
                {error instanceof ApiError && error.correlationId ? ` (reference ${error.correlationId})` : ''}
              </Alert>
            )}

            <TextField size="medium" label="Email" value={username} onChange={(e) => setUsername(e.target.value)} autoComplete="username" autoFocus required />
            <TextField size="medium" label="Password" type="password" value={password} onChange={(e) => setPassword(e.target.value)} autoComplete="current-password" required />
            <Button type="submit" variant="contained" size="large" disabled={busy || !username.trim() || !password}>
              {busy ? <CircularProgress size={24} color="inherit" /> : 'Log in'}
            </Button>
          </Stack>
        </Paper>
      </Box>
    </Box>
  );
}
