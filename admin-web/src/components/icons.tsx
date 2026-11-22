import type { ReactNode } from 'react'

/**
 * Hand-drawn stroke icons (24x24 grid, currentColor), so the admin needs no icon dependency.
 * Decorative: aria-hidden. A control that shows only an icon must carry its own aria-label.
 */
type IconProps = { className?: string }

function Svg({ className = 'size-5', children }: IconProps & { children: ReactNode }) {
  return (
    <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth={1.8} strokeLinecap="round"
      strokeLinejoin="round" className={className} aria-hidden="true" focusable="false">
      {children}
    </svg>
  )
}

export const IconDashboard = (p: IconProps) => (
  <Svg {...p}><rect x="3" y="3" width="7" height="9" rx="1.5" /><rect x="14" y="3" width="7" height="5" rx="1.5" /><rect x="14" y="12" width="7" height="9" rx="1.5" /><rect x="3" y="16" width="7" height="5" rx="1.5" /></Svg>
)
export const IconUsers = (p: IconProps) => (
  <Svg {...p}><circle cx="9" cy="8" r="3.5" /><path d="M2.5 20c0-3.6 2.9-6 6.5-6s6.5 2.4 6.5 6" /><path d="M16 4.6a3.5 3.5 0 0 1 0 6.8" /><path d="M18.5 14.3c1.8.8 3 2.9 3 5.7" /></Svg>
)
export const IconTransfer = (p: IconProps) => (
  <Svg {...p}><path d="M4 8h15" /><path d="M15 4l4 4-4 4" /><path d="M20 16H5" /><path d="M9 12l-4 4 4 4" /></Svg>
)
export const IconCalendar = (p: IconProps) => (
  <Svg {...p}><rect x="3" y="5" width="18" height="16" rx="2" /><path d="M3 10h18" /><path d="M8 3v4" /><path d="M16 3v4" /><path d="M12 13v3l2 1.5" /></Svg>
)
export const IconSliders = (p: IconProps) => (
  <Svg {...p}><path d="M4 6h10" /><path d="M18 6h2" /><circle cx="16" cy="6" r="2" /><path d="M4 12h3" /><path d="M11 12h9" /><circle cx="9" cy="12" r="2" /><path d="M4 18h12" /><path d="M20 18h0" /><circle cx="18" cy="18" r="2" /></Svg>
)
export const IconShieldCheck = (p: IconProps) => (
  <Svg {...p}><path d="M12 3l7.5 3v5.5c0 4.6-3.2 8.3-7.5 9.5-4.3-1.2-7.5-4.9-7.5-9.5V6L12 3z" /><path d="M8.5 12l2.5 2.5 4.5-5" /></Svg>
)
export const IconClipboard = (p: IconProps) => (
  <Svg {...p}><rect x="5" y="4" width="14" height="17" rx="2" /><path d="M9 4V3h6v1" /><path d="M9 10h6" /><path d="M9 14h6" /><path d="M9 18h3" /></Svg>
)
export const IconLogout = (p: IconProps) => (
  <Svg {...p}><path d="M14 4h4a2 2 0 0 1 2 2v12a2 2 0 0 1-2 2h-4" /><path d="M10 16l-4-4 4-4" /><path d="M6 12h10" /></Svg>
)
export const IconMenu = (p: IconProps) => (
  <Svg {...p}><path d="M4 6h16" /><path d="M4 12h16" /><path d="M4 18h16" /></Svg>
)
export const IconX = (p: IconProps) => (
  <Svg {...p}><path d="M6 6l12 12" /><path d="M18 6L6 18" /></Svg>
)
export const IconSearch = (p: IconProps) => (
  <Svg {...p}><circle cx="11" cy="11" r="6.5" /><path d="M16 16l4.5 4.5" /></Svg>
)
export const IconChevronLeft = (p: IconProps) => (
  <Svg {...p}><path d="M15 5l-7 7 7 7" /></Svg>
)
export const IconChevronRight = (p: IconProps) => (
  <Svg {...p}><path d="M9 5l7 7-7 7" /></Svg>
)
export const IconAlert = (p: IconProps) => (
  <Svg {...p}><path d="M12 3.5L2.5 20h19L12 3.5z" /><path d="M12 10v4.5" /><path d="M12 17.5h0" /></Svg>
)
export const IconCheck = (p: IconProps) => (
  <Svg {...p}><path d="M5 12.5l4.5 4.5L19 7.5" /></Svg>
)
export const IconCheckCircle = (p: IconProps) => (
  <Svg {...p}><circle cx="12" cy="12" r="9" /><path d="M8 12.5l2.8 2.8L16.5 9.5" /></Svg>
)
export const IconXCircle = (p: IconProps) => (
  <Svg {...p}><circle cx="12" cy="12" r="9" /><path d="M9 9l6 6" /><path d="M15 9l-6 6" /></Svg>
)
export const IconCopy = (p: IconProps) => (
  <Svg {...p}><rect x="8" y="8" width="12" height="12" rx="2" /><path d="M16 8V6a2 2 0 0 0-2-2H6a2 2 0 0 0-2 2v8a2 2 0 0 0 2 2h2" /></Svg>
)
export const IconWallet = (p: IconProps) => (
  <Svg {...p}><path d="M4 7a2 2 0 0 1 2-2h11v4" /><rect x="3" y="8" width="18" height="12" rx="2" /><path d="M16 14h2" /></Svg>
)
export const IconLock = (p: IconProps) => (
  <Svg {...p}><rect x="5" y="11" width="14" height="10" rx="2" /><path d="M8 11V7.5a4 4 0 0 1 8 0V11" /></Svg>
)
export const IconUnlock = (p: IconProps) => (
  <Svg {...p}><rect x="5" y="11" width="14" height="10" rx="2" /><path d="M8 11V7.5a4 4 0 0 1 7.6-1.7" /></Svg>
)
export const IconSnowflake = (p: IconProps) => (
  <Svg {...p}><path d="M12 3v18" /><path d="M4.2 7.5l15.6 9" /><path d="M19.8 7.5l-15.6 9" /><path d="M9.5 4.5L12 6.5l2.5-2" /><path d="M9.5 19.5l2.5-2 2.5 2" /></Svg>
)
export const IconUndo = (p: IconProps) => (
  <Svg {...p}><path d="M9 14L4 9l5-5" /><path d="M4 9h10.5a5.5 5.5 0 0 1 0 11H11" /></Svg>
)
export const IconPlus = (p: IconProps) => (
  <Svg {...p}><path d="M12 5v14" /><path d="M5 12h14" /></Svg>
)
export const IconEdit = (p: IconProps) => (
  <Svg {...p}><path d="M4 20h4L19 9l-4-4L4 16v4z" /><path d="M13.5 6.5l4 4" /></Svg>
)
export const IconRefresh = (p: IconProps) => (
  <Svg {...p}><path d="M20 11a8 8 0 0 0-14.6-4.5" /><path d="M5 3v4h4" /><path d="M4 13a8 8 0 0 0 14.6 4.5" /><path d="M19 21v-4h-4" /></Svg>
)
export const IconArrowDownLeft = (p: IconProps) => (
  <Svg {...p}><path d="M17 7L7 17" /><path d="M16 17H7V8" /></Svg>
)
export const IconArrowUpRight = (p: IconProps) => (
  <Svg {...p}><path d="M7 17L17 7" /><path d="M8 7h9v9" /></Svg>
)
export const IconInbox = (p: IconProps) => (
  <Svg {...p}><path d="M3 13l2.5-7.5A2 2 0 0 1 7.4 4h9.2a2 2 0 0 1 1.9 1.5L21 13" /><path d="M3 13v5a2 2 0 0 0 2 2h14a2 2 0 0 0 2-2v-5h-5l-1.5 2.5h-5L8 13H3z" /></Svg>
)
export const IconCoins = (p: IconProps) => (
  <Svg {...p}><ellipse cx="9" cy="7" rx="6" ry="3" /><path d="M3 7v4c0 1.7 2.7 3 6 3s6-1.3 6-3V7" /><path d="M9 14v3c0 1.7 2.7 3 6 3s6-1.3 6-3v-4c0-1.6-2.4-2.9-5.5-3" /></Svg>
)
export const IconBuilding = (p: IconProps) => (
  <Svg {...p}><rect x="4" y="3" width="16" height="18" rx="1.5" /><path d="M9 21v-4h6v4" /><path d="M8 7h2" /><path d="M14 7h2" /><path d="M8 11h2" /><path d="M14 11h2" /></Svg>
)
export const IconExternal = (p: IconProps) => (
  <Svg {...p}><path d="M14 4h6v6" /><path d="M20 4l-9 9" /><path d="M18 14v4a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2V8a2 2 0 0 1 2-2h4" /></Svg>
)
export const IconQueue = (p: IconProps) => (
  <Svg {...p}><path d="M4 7h11" /><path d="M4 12h11" /><path d="M4 17h7" /><path d="M17 15l3 3-3 3" /><path d="M14 18h6" /></Svg>
)
export const IconSwap = (p: IconProps) => (
  <Svg {...p}><circle cx="8" cy="8" r="3" /><path d="M2.5 19c0-3 2.5-5 5.5-5 1.2 0 2.3.3 3.2.9" /><path d="M15 11h6" /><path d="M18 8l3 3-3 3" /><path d="M21 18h-6" /><path d="M18 15l-3 3 3 3" /></Svg>
)
export const IconLedger = (p: IconProps) => (
  <Svg {...p}><path d="M5 4h11a3 3 0 0 1 3 3v13H8a3 3 0 0 1-3-3V4z" /><path d="M5 17a3 3 0 0 1 3-3h11" /><path d="M12 4v10" /><path d="M8.5 8h1.5" /><path d="M14 8h2" /></Svg>
)
export const IconArrowRight = (p: IconProps) => (
  <Svg {...p}><path d="M5 12h14" /><path d="M13 6l6 6-6 6" /></Svg>
)
export const IconClock = (p: IconProps) => (
  <Svg {...p}><circle cx="12" cy="12" r="8.5" /><path d="M12 7.5V12l3 2" /></Svg>
)
export const IconSend = (p: IconProps) => (
  <Svg {...p}><path d="M21 3L10 14" /><path d="M21 3l-7 18-4-7-7-4 18-7z" /></Svg>
)
export const IconFilter = (p: IconProps) => (
  <Svg {...p}><path d="M4 5h16l-6 7.5V19l-4 1.5v-8L4 5z" /></Svg>
)
export const IconCommand = (p: IconProps) => (
  <Svg {...p}><circle cx="11" cy="11" r="6.5" /><path d="M20 20l-4.3-4.3" /><path d="M8.5 11h5" /></Svg>
)
export const IconPause = (p: IconProps) => (
  <Svg {...p}><circle cx="12" cy="12" r="9" /><path d="M10 9v6" /><path d="M14 9v6" /></Svg>
)
export const IconMinusCircle = (p: IconProps) => (
  <Svg {...p}><circle cx="12" cy="12" r="9" /><path d="M8 12h8" /></Svg>
)
export const IconSun = (p: IconProps) => (
  <Svg {...p}><circle cx="12" cy="12" r="4" /><path d="M12 2.5v2M12 19.5v2M4.6 4.6l1.4 1.4M18 18l1.4 1.4M2.5 12h2M19.5 12h2M4.6 19.4L6 18M18 6l1.4-1.4" /></Svg>
)
export const IconMoon = (p: IconProps) => (
  <Svg {...p}><path d="M20 14.5A8 8 0 1 1 9.5 4a6.5 6.5 0 0 0 10.5 10.5z" /></Svg>
)
export const IconSidebar = (p: IconProps) => (
  <Svg {...p}><rect x="3" y="4" width="18" height="16" rx="2" /><path d="M9 4v16" /></Svg>
)
/** The balance mark: a beam on a fulcrum. */
export const IconScale = (p: IconProps) => (
  <Svg {...p}><path d="M12 4v16" /><path d="M8 20h8" /><path d="M4 8h16" /><path d="M4 8l-2 5a3 3 0 0 0 4 0z" /><path d="M20 8l-2 5a3 3 0 0 0 4 0z" /></Svg>
)
