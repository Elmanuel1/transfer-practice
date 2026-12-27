# One line for each value that an app sent: when, the app, its instance, the metric, its tags, and the value. Of a time it is the count.
.resourceMetrics[]
| (.resource.attributes | map({(.key): .value.stringValue}) | add) as $app
| .scopeMetrics[].metrics[]
| .name as $name
| (.gauge // .sum // .histogram).dataPoints[]
| [(.timeUnixNano | tonumber / 1000000 | floor), $app["service.name"], $app["service.instance.id"], $name,
    ((.attributes // []) | map({(.key): .value.stringValue}) | add // {} | tojson), .asDouble // .asInt // .count]
| @tsv
