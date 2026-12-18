import { GridTable } from './grid-table'
import { policyLabel } from './dispatch-policy-model'
import type { Evidence, Finding } from './dispatch-policy-model'
import { choiceLabel, displayTime, formattedNumber, label } from './transport-model'
import { clearanceOptions } from './dispatch-policy-model'
import type { Locale } from './transport-model'
import { Facts } from './transport-ui'

export function DispatchFindings({ findings, locale }: { findings: Finding[]; locale: Locale }) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  return <div className="table-scroll dispatch-policy-table">
    <GridTable gridId="dispatch-policy-findings">
      <thead><tr>
        <th scope="col">{l('Rule','القاعدة')}</th><th scope="col">{l('Outcome','النتيجة')}</th>
        <th scope="col">{l('Reason and evidence','السبب والأدلة')}</th>
      </tr></thead>
      <tbody>{findings.map(item => <tr key={item.rule} data-finding={item.reason}>
        <th scope="row">{policyLabel(item.rule, locale)}</th>
        <td><span className="dispatch-policy-badge" data-outcome={item.outcome}>{policyLabel(item.outcome, locale)}</span></td>
        <td>{policyLabel(item.reason, locale)}
          {!!item.evidence.length && <small className="tr-secondary"><bdi>{item.evidence.join(' · ')}</bdi></small>}
          {item.exceptionAllowed && <small className="tr-secondary">{l('An authorized exception can be requested.', 'يمكن طلب استثناء معتمد.')}</small>}
        </td>
      </tr>)}</tbody>
    </GridTable>
  </div>
}

export function DispatchEvidenceDetails({ evidence, locale }: { evidence: Evidence; locale: Locale }) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const v = evidence.values
  return <Facts entries={[
    { label: l('Source reference', 'مرجع المصدر'), value: <bdi>{v.sourceReference}</bdi> },
    { label: l('Accepted by', 'اعتمده'), value: <><bdi>{evidence.acceptedBy}</bdi> · {displayTime(evidence.acceptedAt,locale)}</> },
    ...(v.customsClearance ? [
      { label: l('Customs clearance', 'التخليص الجمركي'), value: choiceLabel(clearanceOptions,v.customsClearance,locale) },
      { label: l('Clearance reference and expiry', 'مرجع التخليص وانتهاء الصلاحية'), value: [v.clearanceReference,v.clearanceExpiresOn].filter(Boolean).join(' · ') || '—' },
    ] : []),
    ...(v.measuredWeightTonnes!=null ? [{ label: l('Measured weight', 'الوزن المقاس'), value:
      `${formattedNumber(v.measuredWeightTonnes,locale)} ${l('t','طن')} · ${displayTime(v.weightObservedAt,locale)}` }] : []),
    ...(v.reeferTemperatureC!=null ? [{ label: l('Reefer temperature', 'درجة حرارة التبريد'), value:
      `${formattedNumber(v.reeferTemperatureC,locale)} °C · ${displayTime(v.temperatureObservedAt,locale)}` }] : []),
  ]} />
}
