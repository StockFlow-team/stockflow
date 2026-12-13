
import { esES } from '@mui/material/locale'
import { createTheme } from '@mui/material/styles'

export const stockFlowTheme = createTheme({
  palette: {
    mode: 'light',

    primary: {
      main: '#2563EB',
      dark: '#1D4ED8',
    },

    secondary: {
      main: '#14243B',
    },

    background: {
      default: '#F5F7FB',
      paper: '#FFFFFF',
    },

    success: {
      main: '#15803D',
    },

    warning: {
      main: '#B45309',
    },

    error: {
      main: '#B91C1C',
    },

    text: {
      primary: '#172B45',
      secondary: '#64748B',
    },
  },

  typography: {
    fontFamily: 'Arial, Helvetica, sans-serif',
    h4: {
      fontWeight: 700,
    },
    h5: {
      fontWeight: 700,
    },
    h6: {
      fontWeight: 600,
    },
    button: {
      textTransform: 'none',
      fontWeight: 600,
    },
  },

  shape: {
    borderRadius: 8,
  },

  components: {
    MuiAlert: esES.components?.MuiAlert,
    MuiAutocomplete: {
      defaultProps: {
        ...esES.components?.MuiAutocomplete?.defaultProps,
        openText: 'Abrir',
        noOptionsText: 'No se encontraron productos.',
      },
    },
    MuiButton: {
      defaultProps: {
        disableElevation: true,
      },
    },
    MuiCard: {
      styleOverrides: {
        root: {
          border: '1px solid #E2E8F0',
          boxShadow: 'none',
        },
      },
    },
  },
})
