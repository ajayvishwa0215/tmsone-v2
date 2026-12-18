import { readStoredPreference } from './stored-preferences'

const storageKey = 'tmsone.sign-in.design'

export const signInDesigns = {
  terminal: {
    name: { en: 'Terminal', ar: 'المحطة', fr: 'Terminal' },
    tagline: { en: ['Plan with confidence.', 'Deliver with control.'], ar: ['خطّط بثقة.', 'وأدر كل عملية تسليم.'],
      fr: ['Planifiez sereinement.', 'Maîtrisez chaque livraison.'] },
  },
  corridor: {
    name: { en: 'Corridor', ar: 'الطريق', fr: 'Corridor' },
    tagline: { en: ['Every kilometre.', 'Accounted for.'], ar: ['كل كيلومتر', 'محسوب بدقّة.'], fr: ['Chaque kilomètre compte.'] },
  },
  fleet: {
    name: { en: 'Fleet', ar: 'الأسطول', fr: 'Flotte' },
    tagline: { en: ['Your fleet. In focus.'], ar: ['أسطولك أمامك.'], fr: ['Votre flotte en un coup d’œil.'] },
  },
} as const

export type SignInDesign = keyof typeof signInDesigns
export const defaultSignInDesign: SignInDesign = 'terminal'
export const signInDesignChoices = Object.keys(signInDesigns) as SignInDesign[]

export function readSignInDesign(): SignInDesign {
  try {
    const preference = readStoredPreference(storageKey)
    return signInDesignChoices.find(design => design === preference) ?? defaultSignInDesign
  } catch {
    return defaultSignInDesign
  }
}

export function saveSignInDesign(design: SignInDesign) {
  window.localStorage.setItem(storageKey, design)
}
