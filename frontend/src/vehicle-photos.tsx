import { useEffect, useRef, useState } from 'react'
import { api, ApiError } from './api'
import { EntryDrawer } from './entry-drawer'
import { ImagePicker } from './image-picker'
import { formattedNumber, label } from './transport-model'
import type { Locale } from './transport-model'
import { Block, Empty } from './transport-ui'
import './vehicle-photos.css'

const photoLimit = 8
const maxPhotoBytes = 5 * 1024 * 1024

type Photo = { id: string; filename: string; width: number; height: number }
type Props = { base: string; resourceId: string; locale: Locale; canUpdate: boolean; title: string }

function Image({ src, alt, locale }: { src: string; alt: string; locale: Locale }) {
  const [failed, setFailed] = useState(false)
  return failed
    ? <span className="vehicle-photo-failed">{label(locale, 'Image could not be loaded.', 'تعذّر تحميل الصورة.')}</span>
    : <img src={src} alt={alt} decoding="async" onError={() => setFailed(true)} />
}

export function VehiclePhotos({ base, resourceId, locale, canUpdate, title }: Props) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const endpoint = `${base}/resources/${resourceId}/photos`
  const [photos, setPhotos] = useState<Photo[]>()
  const [readFailed, setReadFailed] = useState(false)
  const [revision, setRevision] = useState(0)
  const [preview, setPreview] = useState<Photo>()
  const [confirmation, setConfirmation] = useState<string>()
  const [pending, setPending] = useState(false)
  const [notice, setNotice] = useState('')
  const [failure, setFailure] = useState('')
  const operation = useRef<AbortController | null>(null)

  useEffect(() => {
    const request = new AbortController()
    api<Photo[]>(endpoint, { signal: request.signal })
      .then(result => { if (!request.signal.aborted) setPhotos(result) })
      .catch(() => { if (!request.signal.aborted) setReadFailed(true) })
    return () => request.abort()
  }, [endpoint, revision])

  useEffect(() => () => operation.current?.abort(), [])

  function refresh() {
    setPhotos(undefined)
    setReadFailed(false)
    setRevision(value => value + 1)
  }

  async function change(work: (signal: AbortSignal) => Promise<void>, success: string) {
    if (operation.current) return
    const request = new AbortController()
    operation.current = request
    setPending(true)
    setNotice('')
    setFailure('')
    try {
      await work(request.signal)
      if (!request.signal.aborted) setNotice(success)
    } catch (error) {
      if (request.signal.aborted) return
      if (error instanceof ApiError && error.status === 409) {
        refresh()
        setFailure(l('The photo list changed. Review the images and try again.', 'تغيّرت قائمة الصور. راجع الصور وحاول مرة أخرى.'))
      } else if (error instanceof ApiError && error.status === 403) {
        setFailure(l('You do not have permission to change vehicle photos.', 'ليست لديك صلاحية تعديل صور المركبة.'))
      } else if (error instanceof ApiError && [400, 413, 415, 422].includes(error.status)) {
        setFailure(l('Choose a supported image up to 5 MiB that opens correctly.', 'اختر صورة بتنسيق مدعوم يمكن فتحها وحجمها لا يتجاوز ٥ ميبيبايت.'))
      } else {
        setFailure(l('The change could not be saved. Try again.', 'تعذّر حفظ التغيير. حاول مرة أخرى.'))
      }
    } finally {
      operation.current = null
      if (!request.signal.aborted) setPending(false)
    }
  }

  function upload(file: File) {
    if (!canUpdate || !photos || photos.length >= photoLimit || pending) return
    if (!file.size || file.size > maxPhotoBytes) {
      setNotice('')
      setFailure(l('Choose a nonempty image up to 5 MiB.', 'اختر صورة غير فارغة بحجم لا يتجاوز ٥ ميبيبايت.'))
      return
    }
    const body = new FormData()
    body.set('file', file)
    void change(async signal => {
      const photo = await api<Photo>(endpoint, { method: 'POST', body, signal })
      if (!signal.aborted) setPhotos(current => [photo, ...(current ?? [])])
    }, l('Photo attached.', 'تم إرفاق الصورة.'))
  }

  function remove(photo: Photo) {
    void change(async signal => {
      await api(`${endpoint}/${photo.id}`, { method: 'DELETE', signal })
      if (!signal.aborted) {
        setPhotos(current => current?.filter(item => item.id !== photo.id))
        setConfirmation(undefined)
      }
    }, l('Photo removed.', 'تمت إزالة الصورة.'))
  }

  return <Block title={title} className="vehicle-photos">
    <div aria-busy={pending || (!photos && !readFailed)}>
      {readFailed && <div className="vehicle-photo-message">
        <p role="alert" className="tr-error">{l('Photos could not be loaded.', 'تعذّر تحميل الصور.')}</p>
        <button type="button" className="small-button" onClick={refresh}>{l('Retry', 'إعادة المحاولة')}</button>
      </div>}
      {!photos && !readFailed && <p role="status" className="tr-note">{l('Loading photos…', 'جارٍ تحميل الصور…')}</p>}
      {photos && <>
        {photos.length > 0 ? <ul className="vehicle-photo-gallery">
          {photos.map(photo => <li className="vehicle-photo-card" key={photo.id}>
            <button type="button" className="vehicle-photo-thumb" onClick={() => setPreview(photo)}
              aria-label={l('Preview photo', 'معاينة الصورة') + ` · ${photo.filename}`}>
              <Image src={`${endpoint}/${photo.id}`} alt="" locale={locale} />
            </button>
            <div className="vehicle-photo-caption">
              <bdi>{photo.filename}</bdi>
              {canUpdate && (confirmation === photo.id ? <div className="vehicle-photo-actions">
                <button type="button" className="small-button" onClick={() => setConfirmation(undefined)} disabled={pending}>
                  {l('Cancel', 'إلغاء')}
                </button>
                <button type="button" className="small-button vehicle-photo-delete" onClick={() => remove(photo)} disabled={pending}>
                  {l('Confirm removal', 'تأكيد الإزالة')}
                </button>
              </div> : <button type="button" className="small-button" onClick={() => setConfirmation(photo.id)} disabled={pending}
                aria-label={l('Remove photo', 'إزالة الصورة') + ` · ${photo.filename}`}>
                {l('Remove', 'إزالة')}
              </button>)}
            </div>
          </li>)}
        </ul> : !canUpdate && <Empty locale={locale}>{l('No photos attached.', 'لا توجد صور مرفقة.')}</Empty>}
        {canUpdate && (photos.length < photoLimit
          ? <ImagePicker locale={locale} disabled={pending} onChoose={upload} label={l('Add photo', 'إضافة صورة')}
            hint={l('PNG, JPEG or WebP, up to 5 MB each. Up to 8 photos.', 'PNG أو JPEG أو WebP، حتى ٥ ميغابايت لكل صورة. يمكن إرفاق ٨ صور.')}/>
          : <p className="tr-note">{l('The 8-photo limit has been reached.', 'تم بلوغ الحد الأقصى البالغ ٨ صور.')}</p>)}
      </>}
      {failure && <p className="tr-error" role="alert">{failure}</p>}
      {notice && <p className="tr-success" role="status">{notice}</p>}
      {pending && <p className="tr-note" role="status">{l('Saving photo changes…', 'جارٍ حفظ تغييرات الصور…')}</p>}
    </div>
    {preview && <EntryDrawer title={l('Photo preview', 'معاينة الصورة')} wide onClose={() => setPreview(undefined)}>
      <figure className="vehicle-photo-preview">
        <Image key={preview.id} src={`${endpoint}/${preview.id}`} alt={preview.filename} locale={locale} />
        <figcaption><bdi>{preview.filename}</bdi><bdi>{formattedNumber(preview.width, locale)} × {formattedNumber(preview.height, locale)}</bdi></figcaption>
      </figure>
      <a className="small-button" href={`${endpoint}/${preview.id}`} download={preview.filename}>{l('Download photo', 'تنزيل الصورة')}</a>
    </EntryDrawer>}
  </Block>
}
