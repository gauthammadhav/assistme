/**
 * Senior-accessible, modern color palette based on high-contrast, low-glare guidelines:
 * - Primary brand / trust: Deep Navy & Teal
 * - Background: Warm off-white / cream (avoids pure white glare and dark-mode eye strain)
 * - Main text: Near-black dark navy for strong contrast
 * - Primary action: Warm orange (noticeable, used sparingly for main Start CTA)
 * - Success / confirmation: Medium-saturation soft green
 * - Errors / warnings: Accessible red (always paired with icon + descriptive text)
 */
export const Colors = {
  // Primary brand / trust
  brandPrimary: '#163A5F',
  brandSecondary: '#0F766E',
  brandTint: '#E8F0F8',
  brandBorder: '#B9CDE2',

  // Backgrounds & surfaces
  background: '#F7F5F0',
  surface: '#FCFBF8',
  surfaceMuted: '#EFECE4',
  surfaceBorder: '#D6D1C4',

  // Main text
  textPrimary: '#111827',
  textSecondary: '#334155',
  textOnColor: '#FFFFFF',

  // Primary action button (Warm Orange)
  primaryAction: '#C2410C',
  primaryActionPressed: '#9A3412',

  // Success / confirmation (Medium soft green)
  success: '#2E7D5B',
  successSurface: '#E9F5EF',
  successBorder: '#9ED2B8',

  // Errors / warnings (Red - always paired with icon + text)
  warning: '#B91C1C',
  warningSurface: '#FEF2F2',
  warningBorder: '#F5B8B8',

  // Disabled state
  disabledBg: '#E2DFD7',
  disabledText: '#6B7280',
} as const;
