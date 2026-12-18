type PasswordCredentialConstructor = new (options: { id: string; password: string }) => Credential

export function offerPasswordSave(username: string, password: string) {
  const PasswordCredential = (window as Window & { PasswordCredential?: PasswordCredentialConstructor }).PasswordCredential
  if (!window.isSecureContext || !PasswordCredential || !navigator.credentials?.store) return

  // Offer the authenticated credential to the browser before the password form is removed.
  // The browser controls consent, storage, and subsequent autofill.
  try {
    void navigator.credentials.store(new PasswordCredential({ id: username, password })).catch(() => undefined)
  } catch {
    // Credential Manager availability must not interrupt a successful sign-in.
  }
}
