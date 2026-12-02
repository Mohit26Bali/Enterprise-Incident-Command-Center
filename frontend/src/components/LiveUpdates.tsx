import { Alert, Snackbar } from '@mui/material';
import { useLiveIncidentUpdates } from '../api/liveUpdates';
import { STATE_LABEL } from '../pages/incidents/rules';

/**
 * Keeps the screens in step with ServiceNow (D44): it listens to the live feed of incident changes, which makes the lists and the
 * open incident read their data again, and shows a short note: "INC0010011 is now Resolved". It shows nothing else and is mounted
 * once, in the frame of every logged-in page.
 */
export function LiveUpdates() {
  const { change, dismiss } = useLiveIncidentUpdates();
  const label = change ? ((STATE_LABEL as Record<string, string>)[change.state] ?? change.state) : '';
  return (
    <Snackbar open={change !== null} autoHideDuration={6000} onClose={(_, reason) => reason !== 'clickaway' && dismiss()} anchorOrigin={{ vertical: 'bottom', horizontal: 'left' }}>
      <Alert severity="info" variant="filled" onClose={dismiss} data-testid="live-change">
        {change ? `${change.number} is now ${label}` : ''}
      </Alert>
    </Snackbar>
  );
}
