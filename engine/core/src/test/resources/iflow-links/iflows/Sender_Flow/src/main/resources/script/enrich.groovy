import com.sap.gateway.ip.core.customdev.util.Message

def Message processData(Message message) {
    def region = message.getHeaders().get('Region')
    message.setProperty("Enriched", "yes")
    message.setHeader("Dyn_" + region, "x") // a name built at run time is not listed
    message.setHeader('X-Id', '42')
    message.getHeader('x-id', String) // the same header: Camel ignores case
    message.getHeader('DeleteOnly', String)
    message.setProperty('Prop', '1')
    message.getProperty('prop') // another property: properties keep their case
    return message
}
