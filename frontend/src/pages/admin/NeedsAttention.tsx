import type { ReactNode } from 'react';
import { Link as RouterLink } from 'react-router-dom';
import { Box, Paper, Typography } from '@mui/material';
import { useIncidents } from '../../api/incidents';
import { useMajorIncidents } from '../../api/majorIncidents';
import { ErrorAlert, ListSkeleton, MajorStatusChip, StateChip, timeAgo } from '../../components/common';

/** How many records are read to find the urgent ones, and how many of them are shown. */
const LOOK_AT = 50;
const SHOW = 5;

function Panel({ title, note, allPath, allLabel, children }: { title: string; note: string; allPath: string; allLabel: string; children: ReactNode }) {
  return (
    <Paper sx={{ display: 'flex', flexDirection: 'column', minWidth: 0 }}>
      <Box sx={{ px: 2, py: 1.5, borderBottom: 1, borderColor: 'divider' }}>
        <Typography variant="h6" component="h2">
          {title}
        </Typography>
        <Typography variant="caption" color="text.secondary">
          {note}
        </Typography>
      </Box>
      <Box sx={{ flexGrow: 1 }}>{children}</Box>
      <Box sx={{ px: 2, py: 1.25, borderTop: 1, borderColor: 'divider', fontSize: 14 }}>
        <RouterLink to={allPath}>{allLabel}</RouterLink>
      </Box>
    </Paper>
  );
}

/** One record in a panel: what it is (a link), its number and age underneath, and its state on the right. */
function Row({ to, title, detail, state }: { to: string; title: string; detail: string; state: ReactNode }) {
  return (
    <Box component="li" sx={{ display: 'flex', alignItems: 'center', gap: 1.5, px: 2, py: 1, borderTop: 1, borderColor: 'divider', '&:first-of-type': { borderTop: 0 } }}>
      <Box sx={{ minWidth: 0, mr: 'auto' }}>
        <Typography noWrap variant="body2" title={title}>
          <RouterLink to={to}>{title}</RouterLink>
        </Typography>
        <Typography variant="caption" color="text.secondary">
          {detail}
        </Typography>
      </Box>
      {state}
    </Box>
  );
}

const list = { listStyle: 'none', m: 0, p: 0 };

function Nothing({ text }: { text: string }) {
  return (
    <Typography color="text.secondary" variant="body2" sx={{ px: 2, py: 2 }}>
      {text}
    </Typography>
  );
}

/**
 * What somebody should look at now: open priority 1 incidents and major incidents that are not yet resolved. Both come from the
 * ordinary list endpoints (the newest records), so no new endpoint is needed; the summary tiles above give the full counts.
 */
export function NeedsAttention() {
  const incidents = useIncidents({ scope: 'all', page: 0, size: LOOK_AT });
  const majors = useMajorIncidents({ page: 0, size: LOOK_AT });

  const critical = (incidents.data?.items ?? []).filter((i) => i.priority === 1 && (i.state === 'NEW' || i.state === 'IN_PROGRESS' || i.state === 'ON_HOLD')).slice(0, SHOW);
  const active = (majors.data?.items ?? []).filter((m) => m.status === 'DECLARED' || m.status === 'MITIGATING').slice(0, SHOW);

  return (
    <Box sx={{ display: 'grid', gap: 2, gridTemplateColumns: { xs: 'minmax(0, 1fr)', md: 'repeat(2, minmax(0, 1fr))' } }}>
      <Panel title="Critical incidents to handle" note={`Open priority 1, newest first (from the ${LOOK_AT} newest incidents)`} allPath="/incidents" allLabel="Open the incident list">
        <ErrorAlert error={incidents.error} />
        {incidents.isLoading && <ListSkeleton rows={SHOW} />}
        {incidents.data && critical.length === 0 && <Nothing text="No open priority 1 incident among them." />}
        <Box component="ul" sx={list}>
          {critical.map((i) => (
            <Row key={i.id} to={`/incidents/${i.id}`} title={i.shortDescription} detail={`${i.number}, opened ${timeAgo(i.createdAt)}`} state={<StateChip state={i.state} />} />
          ))}
        </Box>
      </Panel>
      <Panel title="Major incidents in progress" note={`Declared or mitigating (from the ${LOOK_AT} newest major incidents)`} allPath="/major-incidents" allLabel="Open the major incident list">
        <ErrorAlert error={majors.error} />
        {majors.isLoading && <ListSkeleton rows={SHOW} />}
        {majors.data && active.length === 0 && <Nothing text="No major incident is being worked on." />}
        <Box component="ul" sx={list}>
          {active.map((m) => (
            <Row key={m.id} to={`/major-incidents/${m.id}`} title={m.summary} detail={`#${m.id}, declared ${timeAgo(m.declaredAt)}`} state={<MajorStatusChip status={m.status} />} />
          ))}
        </Box>
      </Panel>
    </Box>
  );
}
