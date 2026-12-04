-- MeasurementQueryRepository.findSensorDetail: one sensor with all its parameters, each with its latest reading.
select "public"."sensors"."id",
       "public"."sensors"."name",
       "public"."sensors"."x",
       "public"."sensors"."y",
       "public"."sensors"."z",
       "public"."sensors"."active",
       "public"."sensors"."comment",
       "public"."sensors"."version",
       "public"."sensors"."fulcrum_id",
       "public"."sensors"."das_sensor_alias",
       "public"."sensors"."main_experiment",
       "public"."sensors"."das",
       "public"."sensors"."last_fulcrum_refresh_at",
       "public"."experiments"."id",
       "public"."experiments"."name",
       "public"."experiments"."start",
       "public"."experiments"."end",
       "public"."experiments"."comment",
       "public"."experiments"."version",
       (select count(*)
        from "public"."experiment_sensor"
        where "public"."experiment_sensor"."experiment_id" = "public"."experiments"."id")                                                                                                                                                                              as "sensorCount",
       array(select "public"."experiment_organisation"."organisation_id" from "public"."experiment_organisation" where "public"."experiment_organisation"."experiment_id" = "public"."experiments"."id" order by "public"."experiment_organisation"."organisation_id") as "organisationIds",
       "public"."sensor_parameter"."id",
       "public"."sensor_parameter"."sensor_id",
       "public"."sensor_parameter"."name",
       "public"."sensor_parameter"."das_parameter_alias",
       "public"."sensor_parameter"."type_id",
       "public"."sensor_parameter"."unit",
       "public"."sensor_parameter"."formula_id",
       "public"."sensor_parameter"."active",
       "public"."sensor_parameter"."version",
       "public"."sensor_parameter"."lower_alarm_limit",
       "public"."sensor_parameter"."upper_alarm_limit",
       "public"."sensor_parameter"."lower_range_limit",
       "public"."sensor_parameter"."upper_range_limit",
       "public"."sensor_parameter"."notification_active",
       "public"."sensor_parameter"."closely_monitored",
       "public"."sensor_parameter"."lower_special_alarm_limit",
       "public"."sensor_parameter"."upper_special_alarm_limit",
       "public"."sensor_parameter"."timeout",
       "public"."sensor_parameter"."notification_trigger_count",
       "public"."sensor_parameter"."deleted_at",
       "public"."formulas"."id",
       "public"."formulas"."expression",
       "public"."formulas"."version",
       "public"."sensor_types"."id",
       "public"."sensor_types"."name",
       "public"."sensor_types"."version",
       "latest_readings"."timestamp",
       "latest_readings"."norm_value",
       "latest_readings"."raw_value",
       "latest_readings"."das_key",
       "latest_readings"."status"
from "public"."sensors"
         left outer join "public"."experiments" on "public"."sensors"."main_experiment" = "public"."experiments"."id"
         left outer join "public"."sensor_parameter"
                         on ("public"."sensor_parameter"."sensor_id" = "public"."sensors"."id" and
                             "public"."sensor_parameter"."deleted_at" is null)
         left outer join "public"."formulas" on "public"."sensor_parameter"."formula_id" = "public"."formulas"."id"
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
where "public"."sensors"."id" = cast(:'sensor_id' as uuid)
order by "public"."sensor_parameter"."id" asc;
