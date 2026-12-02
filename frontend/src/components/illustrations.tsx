import { Box, Typography } from '@mui/material';
import { InboxIcon } from './icons';

/** What a list says when it has nothing to show: the reason, and what to do next. */
export function EmptyState({ message }: { message: string }) {
  return (
    <Box sx={{ py: 6, display: 'flex', flexDirection: 'column', alignItems: 'center', gap: 1, textAlign: 'center' }}>
      <Box sx={{ width: 48, height: 48, borderRadius: '50%', bgcolor: 'background.default', color: 'text.secondary', display: 'flex', alignItems: 'center', justifyContent: 'center' }}>
        <InboxIcon size={22} />
      </Box>
      <Typography sx={{ fontWeight: 600 }}>{message}</Typography>
      <Typography variant="body2" color="text.secondary">
        Change the filters or the search to see more.
      </Typography>
    </Box>
  );
}
