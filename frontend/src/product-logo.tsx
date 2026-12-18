import { useState, type ReactNode } from 'react'

export function ProductLogo({ url, className, fallback }: { url?: string; className: string; fallback: ReactNode }) {
  const [failed, setFailed] = useState<string>()
  return url && failed !== url
    ? <img className={className} src={url} alt="tmsOne.ai" onError={() => setFailed(url)} />
    : fallback
}
