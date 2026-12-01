-- MeasurementQueryRepository.findChartData: das_key of the newest reading of one parameter.
select "public"."sensor_reading_secured"."das_key" from "public"."sensor_reading_secured" where "public"."sensor_reading_secured"."sensor_parameter_id" = cast(:'param_id' as uuid) order by "public"."sensor_reading_secured"."timestamp" desc fetch next 1 rows only;
