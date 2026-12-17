import groovy.json.JsonOutput

/*
 * Probe of the Message's property map (fidelity row `setProperties`, an assumption until this runs on a tenant):
 * whether setProperty(name, null) removes the property, whether getProperties() is the exchange's own map, and
 * what setProperties does with a null value and with the map getProperties() returned. Each case uses its own
 * property names and reports them afterwards, or its exception (class + message), in the JSON response.
 * The two setProperties cases replace all properties, the runtime's too, so they run last and the properties the
 * step started with are put back at the end.
 * Untyped, so the same file runs in a Groovy Script 1.x and a 2.x step.
 */
def processData(message) {
    def original = new LinkedHashMap(message.getProperties())
    def results = new LinkedHashMap()
    def names = { String prefix -> message.getProperties().keySet().findAll { it.startsWith(prefix) }.sort() }
    def attempt = { String name, String prefix, Closure c ->
        try {
            def extra = c()
            results[name] = [properties: names(prefix)] + (extra instanceof Map ? extra : [:])
        } catch (Throwable t) {
            results[name] = [exception: t.getClass().getName(), message: String.valueOf(t.getMessage()).take(500),
                             properties: names(prefix)]
        }
    }

    try {
        attempt('setProperty(name, null)', 'probeNull') {
            message.setProperty('probeNullSet', '1')
            message.setProperty('probeNullSet', null)
            message.setProperty('probeNullNew', null)
        }
        attempt('put on the map getProperties returned', 'probeMap') {
            message.getProperties().put('probeMapPut', 'x')
            [getProperty: message.getProperty('probeMapPut'), mapClass: message.getProperties().getClass().getName()]
        }
        attempt('setProperties with a null value', 'probeSet') {
            message.setProperty('probeSetBefore', '1')
            message.setProperties([probeSetA: '1', probeSetGone: null])
        }
        attempt('setProperties with the map getProperties returned', 'probeOwn') {
            message.setProperty('probeOwnKept', '1')
            def p = message.getProperties()
            p.put('probeOwnAdded', 'x')
            message.setProperties(p)
        }
    } finally {
        // Back to the properties the step started with; names only in the response, never a tenant's values.
        try {
            message.setProperties(original)
            def now = message.getProperties()
            results['original properties back'] = [
                missing: original.keySet().findAll { !now.containsKey(it) }.sort(),
                extra  : now.keySet().findAll { !original.containsKey(it) }.sort(),
                changed: original.keySet().findAll { now.containsKey(it) && !now.get(it).is(original.get(it)) }.sort()]
        } catch (Throwable t) {
            results['original properties back'] = t.getClass().getName() + ': ' + t.getMessage()
        }
    }
    message.setBody(JsonOutput.prettyPrint(JsonOutput.toJson([probe: 'probe-message', results: results])))
    return message
}
