import { Chip, Paper, Skeleton, Stack, Typography } from '@mui/material';
import { Link as RouterLink, useNavigate } from 'react-router-dom';
import { useState, type FormEvent, type ReactNode } from 'react';
import { Box, Button, TextField } from '@mui/material';
import { useIncidents } from '../api/incidents';
import { useNames } from '../api/lookups';
import { StateChip, formatDateTime, timeAgo } from '../components/common';
import { CheckIcon, InboxIcon, LifebuoyIcon } from '../components/icons';
import { ACCENT_TINT } from '../theme';
import { useAuth } from '../auth/AuthContext';
import { ROLE_ABILITIES, ROLE_LABEL } from '../auth/access';

/** The employee's home: "How can we help?", two big doors (report, follow) and the latest incidents. */
function EmployeeHome() {
  const { user } = useAuth();
  const { loading, teamName } = useNames();
  const navigate = useNavigate();
  const [q, setQ] = useState('');
  const mine = useIncidents({ scope: 'mine', q: '', page: 0, size: 5 });
  if (!user) return null;
  const go = (event: FormEvent) => {
    event.preventDefault();
    navigate(q.trim() ? `/incidents?q=${encodeURIComponent(q.trim())}` : '/incidents');
  };
  const door = (to: string, title: string, text: string, icon: ReactNode) => (
    <Paper component={RouterLink} to={to} sx={{ p: 3, textDecoration: 'none', color: 'inherit', display: 'flex', gap: 2, alignItems: 'center', transition: 'border-color .15s, transform .15s', '&:hover': { borderColor: 'primary.main', transform: 'translateY(-2px)' } }}>
      <Box sx={{ width: 48, height: 48, borderRadius: 2, bgcolor: ACCENT_TINT, color: 'primary.main', display: 'flex', alignItems: 'center', justifyContent: 'center', flexShrink: 0 }}>{icon}</Box>
      <Box>
        <Typography variant="h6" component="h3">
          {title}
        </Typography>
        <Typography variant="body2" color="text.secondary">
          {text}
        </Typography>
      </Box>
    </Paper>
  );
  return (
    <Stack spacing={3}>
      <Box>
        <Typography component="h1" color="text.secondary">
          Welcome, {user.fullName}
        </Typography>
        <Typography variant="h4" component="h2" sx={{ mb: 2 }}>
          How can we help?
        </Typography>
        <Box component="form" onSubmit={go} sx={{ maxWidth: 560 }}>
          <TextField fullWidth size="medium" value={q} onChange={(e) => setQ(e.target.value)} placeholder="Search your incidents" slotProps={{ htmlInput: { 'aria-label': 'Search your incidents' } }} />
        </Box>
        <Stack direction="row" spacing={1} useFlexGap sx={{ alignItems: 'center', flexWrap: 'wrap', mt: 2 }}>
          <Chip size="small" label={ROLE_LABEL[user.role]} />
          {loading ? <Skeleton width={120} /> : <Chip size="small" label={teamName(user.teamId)} variant="outlined" />}
          <Typography variant="body2" color="text.secondary">
            logged in as {user.username}
          </Typography>
        </Stack>
      </Box>

      <Box sx={{ display: 'grid', gap: 2, gridTemplateColumns: { xs: '1fr', sm: 'repeat(2, 1fr)' } }}>
        {door('/incidents/new', 'Get help', 'Contact support to report a problem.', <LifebuoyIcon size={24} />)}
        {door('/incidents', 'Requests', 'See the incidents you reported and what is happening to them.', <InboxIcon size={24} />)}
      </Box>

      <Paper>
        <Typography variant="h6" component="h3" sx={{ p: 2, borderBottom: 1, borderColor: 'divider' }}>
          Your latest incidents
        </Typography>
        {mine.data && mine.data.items.length === 0 && (
          <Typography color="text.secondary" sx={{ p: 2 }}>
            You have not reported an incident yet.
          </Typography>
        )}
        <Stack divider={<Box sx={{ borderTop: 1, borderColor: 'divider' }} />}>
          {(mine.data?.items ?? []).map((i) => (
            <Box key={i.id} sx={{ px: 2, py: 1.5, display: 'flex', gap: 2, alignItems: 'center', flexWrap: 'wrap' }}>
              <RouterLink to={`/incidents/${i.id}`} style={{ flex: '1 1 260px' }}>
                {i.shortDescription}
              </RouterLink>
              <Typography variant="body2" color="text.secondary">
                {i.number}
              </Typography>
              <StateChip state={i.state} />
              <Typography variant="body2" color="text.secondary" title={formatDateTime(i.updatedAt)}>
                {timeAgo(i.updatedAt)}
              </Typography>
            </Box>
          ))}
        </Stack>
        {mine.data && mine.data.total > 5 && (
          <Box sx={{ p: 2 }}>
            <Button component={RouterLink} to="/incidents">
              See all {mine.data.total}
            </Button>
          </Box>
        )}
      </Paper>
    </Stack>
  );
}

/** The landing page after login: who you are, your team, and what your role can do. */
export function HomePage() {
  const { user } = useAuth();
  const { loading, teamName } = useNames();
  if (!user) return null;
  if (user.role === 'EMPLOYEE') return <EmployeeHome />;

  return (
    <Stack spacing={3}>
      <Box>
        <Typography variant="h4" component="h1" gutterBottom>
          Welcome, {user.fullName}
        </Typography>
        <Stack direction="row" spacing={1} useFlexGap sx={{ alignItems: 'center', flexWrap: 'wrap' }}>
          <Chip size="small" label={ROLE_LABEL[user.role]} sx={{ bgcolor: ACCENT_TINT, color: 'primary.dark' }} />
          {loading ? <Skeleton width={120} /> : <Chip size="small" label={teamName(user.teamId)} variant="outlined" />}
          <Typography variant="body2" color="text.secondary">
            logged in as {user.username}
          </Typography>
        </Stack>
      </Box>

      <Paper>
        <Typography variant="h6" component="h2" sx={{ px: 3, py: 2, borderBottom: 1, borderColor: 'divider' }}>
          What you can do as {ROLE_LABEL[user.role].toLowerCase()}
        </Typography>
        <Box component="ul" sx={{ listStyle: 'none', m: 0, p: 0 }}>
          {ROLE_ABILITIES[user.role].map((ability) => (
            <Box component="li" key={ability} sx={{ display: 'flex', gap: 1.5, alignItems: 'flex-start', px: 3, py: 1.5, borderTop: 1, borderColor: 'divider', '&:first-of-type': { borderTop: 0 } }}>
              <Box sx={{ color: 'primary.main', display: 'inline-flex', mt: '2px' }}>
                <CheckIcon size={18} />
              </Box>
              <Typography>{ability}</Typography>
            </Box>
          ))}
        </Box>
      </Paper>
    </Stack>
  );
}
