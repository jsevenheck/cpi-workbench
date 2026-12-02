import com.sap.gateway.ip.core.customdev.util.Message

def Message processData(Message message) {
    def region = message.getHeaders().get('Region')
    message.setProperty("Enriched", "yes")
    message.setHeader("Dyn_" + region, "x") // a name built at run time is not listed
    return message
}
