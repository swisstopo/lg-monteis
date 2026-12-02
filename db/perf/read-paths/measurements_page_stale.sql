-- MeasurementQueryRepository.findPaged, filter newestMeasurement lessThan :stale_before (date filter of the grid), default sort, first page.
select "public"."sensor_parameter"."id",
       coalesce("latest_readings"."das_key",
                (((("public"."sensors"."das" || '__') || "public"."sensors"."das_sensor_alias") || '__') ||
                 "public"."sensor_parameter"."das_parameter_alias")) as "das_key",
       "public"."experiments"."name",
       "public"."sensors"."name",
       "public"."sensor_parameter"."name",
       "latest_readings"."timestamp",
       "latest_readings"."norm_value",
       "latest_readings"."status",
       "public"."sensor_parameter"."unit",
       "public"."sensor_types"."name",
       "public"."sensors"."x",
       "public"."sensors"."y",
       "public"."sensors"."z",
       "public"."sensor_parameter"."lower_alarm_limit",
       "public"."sensor_parameter"."upper_alarm_limit",
       "public"."sensors"."active",
       "public"."sensors"."comment"
from "public"."sensors"
         join "public"."sensor_parameter" on ("public"."sensor_parameter"."sensor_id" = "public"."sensors"."id" and
                                              "public"."sensor_parameter"."deleted_at" is null)
         left outer join "public"."experiments" on "public"."sensors"."main_experiment" = "public"."experiments"."id"
         left outer join "public"."sensor_types" on "public"."sensor_parameter"."type_id" = "public"."sensor_types"."id"
         left outer join lateral (select "public"."sensor_reading_secured"."timestamp",
                                         "public"."sensor_reading_secured"."norm_value",
                                         "public"."sensor_reading_secured"."raw_value",
                                         "public"."sensor_reading_secured"."das_key",
                                         "public"."sensor_reading_secured"."status"
                                  from "public"."sensor_reading_secured"
                                  where "public"."sensor_reading_secured"."sensor_parameter_id" =
                                        "public"."sensor_parameter"."id"
                                  order by "public"."sensor_reading_secured"."timestamp"
                                      desc fetch next 1 rows only) as "latest_readings" on true
where cast("latest_readings"."timestamp" as date) < cast(:'stale_before' as date)
order by "public"."sensor_parameter"."sensor_id" asc, "public"."sensor_parameter"."id" asc
offset 0 rows fetch next :page_size rows only;
