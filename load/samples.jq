# One line for each value that an app sent: when, the app, its instance, the metric, its tags, and the value. Of a time it is the count.
.resourceMetrics[]
| (.resource.attributes | map({(.key): .value.stringValue}) | add) as $app
| .scopeMetrics[].metrics[]
# The collector leaves out a count of 0, and the value of a gauge that has none.
| (if .gauge then "NaN" else 0 end) as $left_out
| .name as $name
| (.gauge // .sum // .histogram // .summary).dataPoints[]
| [(.timeUnixNano | tonumber / 1000000 | floor), $app["service.name"], $app["service.instance.id"], $name,
    ((.attributes // []) | map({(.key): .value.stringValue}) | add // {} | tojson), .asDouble // .asInt // .count // $left_out]
| @tsv
