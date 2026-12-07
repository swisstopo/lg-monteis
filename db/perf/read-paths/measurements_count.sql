-- MeasurementQueryRepository.findPaged, row count without a filter on newestMeasurement, measureValue or dasKey: reads no readings (BASE_TABLE).
select count(*) as "c"
from (select "public"."sensors"."id"
      from "public"."sensors"
               join "public"."sensor_parameter"
                    on ("public"."sensor_parameter"."sensor_id" = "public"."sensors"."id" and
                        "public"."sensor_parameter"."deleted_at" is null)
               left outer join "public"."experiments"
                               on "public"."sensors"."main_experiment" = "public"."experiments"."id"
               left outer join "public"."sensor_types"
                               on "public"."sensor_parameter"."type_id" = "public"."sensor_types"."id") as "t" ("v0");
