DROP TRIGGER tmsone_record_history ON fleet_vehicle_photos;
CREATE TRIGGER tmsone_record_history AFTER INSERT OR DELETE ON fleet_vehicle_photos
FOR EACH ROW EXECUTE FUNCTION public.tmsone_record_change('RESOURCE', $query$
    SELECT to_jsonb(r) FROM (SELECT ($1).tenant_id AS _tenant,($1).branch_id AS _branch,($1).vehicle_id AS _record,
      a.kind AS _kind,($1).id AS id,($1).filename AS filename,($1).content_type AS content_type,
      ($1).width AS width,($1).height AS height FROM public.transport_resources a
      WHERE (a.tenant_id,a.branch_id,a.id)=(($1).tenant_id,($1).branch_id,($1).vehicle_id)) r
$query$, 'photo');

CREATE TRIGGER tmsone_registration_history AFTER INSERT OR UPDATE OF registration_profile ON transport_resources
FOR EACH ROW
EXECUTE FUNCTION public.tmsone_record_change('RESOURCE', $query$
    SELECT jsonb_build_object('_tenant',($1).tenant_id,'_branch',($1).branch_id,'_record',($1).id,'_kind',($1).kind)
         || ($1).registration_profile
$query$, 'registration');
