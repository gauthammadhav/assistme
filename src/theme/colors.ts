/**
 * Minimal, high-contrast color palette matching the clean AssistMe UI.
 * - Background: Soft icy-blue tint (#EDF3FC) to reduce pure-white glare
 * - Brand / Hero: Deep Navy (#0B224E) matching the stencil ASSISTME logo
 * - Start CTA: Accessible Emerald Green (#16803C)
 * - Stop CTA: Neutral Slate (#4B5563)
 */
export const Colors = {
  // Primary brand
  brandPrimary: '#0B224E',
  brandPrimaryPressed: '#081A3D',
  brandSecondary: '#1E40AF',
  brandTint: '#DCE9FE',
  brandHaloOuter: '#E3EEFD',
  brandHaloInner: '#C9DDFC',
  brandBorder: '#C3D6F2',

  // Backgrounds & surfaces
  background: '#EDF3FC',
  surface: '#FFFFFF',
  surfaceMuted: '#F4F7FC',
  surfaceBorder: '#DCE5F2',

  // Main text
  textPrimary: '#0F172A',
  textSecondary: '#475569',
  textMuted: '#64748B',
  textOnColor: '#FFFFFF',

  // Primary Start / Stop actions
  startAction: '#16803C',
  startActionPressed: '#126830',
  stopAction: '#4B5563',
  stopActionPressed: '#374151',

  // Kept for compatibility
  primaryAction: '#0B224E',
  primaryActionPressed: '#081A3D',

  // Status / feedback
  success: '#16803C',
  successSurface: '#EAF7EF',
  successBorder: '#A7DFBA',

  warning: '#B91C1C',
  warningPressed: '#991B1B',
  warningSurface: '#FEF2F2',
  warningBorder: '#FECACA',

  attentionBg: '#FEF3C7',
  attentionText: '#92400E',

  // Disabled state
  disabledBg: '#CBD5E1',
  disabledText: '#64748B',
} as const;
