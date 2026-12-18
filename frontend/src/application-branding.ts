export const applicationBrandingPath = '/api/v1/system/branding'
export const defaultApplicationCopyright = '© Information Dynamics'
export const defaultApplicationIcon = '/icons/tmsone-192.png'

export type ApplicationBranding = { copyrightText: string; logoVersion: string | null; iconVersion: string | null }

export const applicationLogoPath = (version: string) => `${applicationBrandingPath}/logo?v=${encodeURIComponent(version)}`
export const applicationIconPath = (version: string) => `${applicationBrandingPath}/icon?v=${encodeURIComponent(version)}`
