package pe.serpost;

import com.fasterxml.jackson.databind.ObjectMapper;
import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.filechooser.FileNameExtensionFilter;
import javax.swing.plaf.basic.BasicButtonUI;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.DefaultTableModel;
import java.awt.*;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.*;
import java.util.List;
import java.util.function.Consumer;
import java.util.prefs.Preferences;

/** Cliente de escritorio SERPOST. La persistencia pertenece al servicio remoto. */
public final class App {
  private static final ObjectMapper JSON = new ObjectMapper();
  private static final Preferences SETTINGS = Preferences.userNodeForPackage(App.class);
  private static final Map<String, QuoteData> QUOTES = new java.util.concurrent.ConcurrentHashMap<>();
  private static final Map<String, PaymentData> PAYMENTS = new java.util.concurrent.ConcurrentHashMap<>();
  private static final Map<String, GuideData> GUIDES = new java.util.concurrent.ConcurrentHashMap<>();
  private static final List<Runnable> RECEIPT_REFRESHERS = new ArrayList<>();
  private static String selectedGuideId = "";
  private static String selectedGuideCobroId = "";
  private static String baseUrl = System.getProperty("serpost.url", SETTINGS.get("backend.url", "http://localhost:8081"));
  private static final Color NAVY = new Color(18, 47, 82), BLUE = new Color(0, 110, 180), PALE = new Color(244, 248, 251);
  private static final Color BORDER = new Color(218, 226, 234), TEXT = new Color(35, 48, 62);
  private static final Color MUTED = new Color(102, 116, 130), ROW_ALT = new Color(247, 249, 251);
  private final JFrame frame = new JFrame("SERPOST | Gestión postal");
  private final JLabel connection = new JLabel();
  private JTabbedPane tabs;
  private Component guideTab;
  private Component receiptTab;
  private Component cobroTab;
  private Component logisticsTab;
  private String pendingCobroShipmentId = "";
  private String lastErrorMessage = "";
  private long lastErrorMessageAt;
  private boolean errorDialogVisible;
  private boolean handlingAsyncError;
  private JTextField logisticsGuideCodeField;
  private Runnable refreshGuide = () -> {};
  private Runnable refreshRates = () -> {};
  private Runnable refreshReceipt = () -> {};
  private Runnable refreshCobros = () -> {};
  private Runnable refreshShipmentClients = () -> {};

  public static void main(String[] args) { SwingUtilities.invokeLater(() -> new App().show()); }

  private void show() {
    try { UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName()); } catch (Exception ignored) { }
    applyCorporateDefaults();
    frame.setDefaultCloseOperation(WindowConstants.EXIT_ON_CLOSE);
    frame.setMinimumSize(new Dimension(1000, 680)); frame.setSize(1180, 780); frame.setLocationRelativeTo(null);
    JPanel root = new JPanel(new BorderLayout()); root.setBackground(PALE);
    JPanel header = new JPanel(new BorderLayout()); header.setBackground(NAVY); header.setBorder(new EmptyBorder(12, 18, 12, 18));
    JPanel brand = new JPanel(new GridLayout(0, 1, 2, 2)); brand.setOpaque(false);
    JLabel brandName = new JLabel("SERPOST  /  OPERACIONES"); brandName.setForeground(new Color(190, 211, 231));
    brandName.setFont(brandName.getFont().deriveFont(Font.BOLD, 11f));
    JLabel title = new JLabel("Gestión de envíos"); title.setForeground(Color.WHITE); title.setFont(title.getFont().deriveFont(Font.BOLD, 23f));
    brand.add(brandName); brand.add(title);
    JButton settings = new JButton("Conexión al servicio"); settings.addActionListener(e -> configure());
    header.add(brand, BorderLayout.WEST); header.add(settings, BorderLayout.EAST);
    JPanel workflow = new JPanel(new BorderLayout());
    workflow.setBackground(Color.WHITE);
    workflow.setBorder(new EmptyBorder(9, 18, 9, 18));
    JLabel steps = new JLabel("FLUJO DE SERVICIO    Cliente  >  Envío  >  Tarifa  >  Boleta  >  Cobro  >  Guía  >  Logística");
    steps.setForeground(TEXT);
    steps.setFont(steps.getFont().deriveFont(Font.BOLD, 12f));
    steps.setBorder(BorderFactory.createEmptyBorder(2, 0, 2, 0));
    workflow.add(steps, BorderLayout.CENTER);
    JPanel top = new JPanel(new BorderLayout());
    top.add(header, BorderLayout.NORTH);
    top.add(workflow, BorderLayout.SOUTH);
    tabs = new JTabbedPane();
    tabs.setTabLayoutPolicy(JTabbedPane.SCROLL_TAB_LAYOUT);
    tabs.addTab("Clientes", clientsPanel());
    tabs.addTab("Envíos", shipmentsPanel());
    tabs.addTab("Tarifa", ratesPanel());
    receiptTab = receiptPanel(); tabs.addTab("Boleta", receiptTab);
    cobroTab = cobrosPanel(); tabs.addTab("Cobro", cobroTab);
    guideTab=guidePanel();tabs.addTab("Guía", guideTab);
    logisticsTab = logisticsPanel(); tabs.addTab("Logística", logisticsTab);
    tabs.addTab("Herramientas", adminPanel());
    tabs.addTab("Pruebas", backendTestsPanel());
    tabs.addTab("Arquitectura", architecturePanel());
    String[] workflowSteps={"Cliente","Envío","Tarifa","Boleta","Cobro","Guía","Logística"};
    tabs.addChangeListener(event->{
      int selected=tabs.getSelectedIndex();
      steps.setText(selected>=0&&selected<workflowSteps.length
          ?"FLUJO DE SERVICIO    PASO "+(selected+1)+" DE 7  ·  "+workflowSteps[selected]
          :"HERRAMIENTAS COMPLEMENTARIAS");
      if(selected==1)refreshShipmentClients.run();
      else if(selected==2)refreshRates.run();
      else if(selected==3)refreshReceipt.run();
      else if(selected==4)refreshCobros.run();
    });
    JPanel footer = new JPanel(new BorderLayout()); footer.setBorder(new EmptyBorder(7, 14, 7, 14)); footer.setBackground(Color.WHITE); footer.add(connection, BorderLayout.WEST);
    root.add(top, BorderLayout.NORTH); root.add(tabs, BorderLayout.CENTER); root.add(footer, BorderLayout.SOUTH);
    styleComponentTree(root);
    frame.setContentPane(root); refreshConnection(); frame.setVisible(true);
  }

  private static void applyCorporateDefaults() {
    Font regular = new Font("Segoe UI", Font.PLAIN, 13);
    Font bold = regular.deriveFont(Font.BOLD);
    UIManager.put("defaultFont", regular);
    UIManager.put("Label.font", regular);
    UIManager.put("TextField.font", regular);
    UIManager.put("TextArea.font", regular);
    UIManager.put("ComboBox.font", regular);
    UIManager.put("Button.font", bold);
    UIManager.put("Table.font", regular);
    UIManager.put("TableHeader.font", bold);
    UIManager.put("Table.rowHeight", 32);
    UIManager.put("TabbedPane.font", bold);
    UIManager.put("TabbedPane.selected", BLUE);
    UIManager.put("TabbedPane.focus", BLUE);
    UIManager.put("Button.foreground", Color.BLACK);
    UIManager.put("Button.disabledText", Color.BLACK);
    UIManager.put("Button.background", Color.WHITE);
    UIManager.put("TextField.background", Color.WHITE);
    UIManager.put("ComboBox.background", Color.WHITE);
    UIManager.put("Table.background", Color.WHITE);
    UIManager.put("Table.gridColor", BORDER);
    UIManager.put("TableHeader.background", new Color(239, 243, 247));
    UIManager.put("TableHeader.foreground", NAVY);
    UIManager.put("TextField.margin", new Insets(6, 8, 6, 8));
    UIManager.put("Button.margin", new Insets(7, 12, 7, 12));
  }

  private static void styleComponentTree(Component component) {
    if(component instanceof JButton button) {
      button.setUI(new BasicButtonUI());
      String label=button.getText()==null?"":button.getText().trim().toLowerCase(Locale.ROOT);
      boolean danger=label.contains("eliminar")||label.contains("delete");
      boolean primary=!danger&&(label.startsWith("registrar")||label.startsWith("calcular")
          ||label.startsWith("generar")||label.startsWith("asignar")||label.startsWith("clasificar")
          ||label.startsWith("subir")||label.startsWith("continuar")||label.startsWith("evaluar")
          ||label.startsWith("simular"));
      if(primary)button.setBackground(new Color(225, 238, 248));
      else if(danger)button.setBackground(new Color(255, 248, 247));
      else button.setBackground(Color.WHITE);
      button.setForeground(Color.BLACK);
      button.setFont(button.getFont().deriveFont(Font.BOLD, 12f));
      button.setFocusPainted(false);
      button.setOpaque(true);
      button.setBorder(BorderFactory.createCompoundBorder(
          BorderFactory.createLineBorder(BORDER), BorderFactory.createEmptyBorder(6, 11, 6, 11)));
    } else if(component instanceof JTextField input) {
      input.setFont(input.getFont().deriveFont(13f));
      input.setBorder(BorderFactory.createCompoundBorder(
          BorderFactory.createLineBorder(BORDER), BorderFactory.createEmptyBorder(6, 8, 6, 8)));
      if(!input.isEditable())input.setBackground(new Color(244, 247, 250));
    } else if(component instanceof JComboBox<?> combo) {
      combo.setFont(combo.getFont().deriveFont(13f));
    } else if(component instanceof JTextArea area) {
      area.setFont(area.getFont().deriveFont(13f));
    }
    if(component instanceof Container container)
      for(Component child:container.getComponents())styleComponentTree(child);
  }

  private JPanel page(String heading, String subtitle) {
    JPanel p = new JPanel(new BorderLayout(10, 10)); p.setBackground(PALE); p.setBorder(new EmptyBorder(18, 18, 18, 18));
    JPanel intro = new JPanel(new GridLayout(0,1,3,3)); intro.setOpaque(false);
    JLabel h = new JLabel(heading); h.setFont(h.getFont().deriveFont(Font.BOLD, 22f)); h.setForeground(NAVY);
    JLabel s = new JLabel(subtitle); s.setForeground(MUTED); intro.add(h); intro.add(s); p.add(intro, BorderLayout.NORTH); return p;
  }
  private JTextField field(JPanel form, String label, String value) {
    JPanel cell = new JPanel(new BorderLayout(3,4)); cell.setOpaque(false); cell.add(new JLabel(label), BorderLayout.NORTH);
    JTextField input = new JTextField(value, 16); cell.add(input, BorderLayout.CENTER); form.add(cell); return input;
  }
  private JTextField fieldWithError(JPanel form,String label,String value,JLabel error){
    JPanel cell=new JPanel(new BorderLayout(3,4));cell.setOpaque(false);cell.add(new JLabel(label),BorderLayout.NORTH);
    JTextField input=new JTextField(value,16);cell.add(input,BorderLayout.CENTER);cell.add(error,BorderLayout.SOUTH);form.add(cell);return input;
  }
  private static JLabel inlineErrorLabel(){
    JLabel error=new JLabel(" ");error.setForeground(new Color(180,35,35));
    error.setFont(error.getFont().deriveFont(Font.PLAIN,11f));return error;
  }
  private JComboBox<String> combo(JPanel form, String label, String... values) {
    JPanel cell = new JPanel(new BorderLayout(3,4)); cell.setOpaque(false); cell.add(new JLabel(label), BorderLayout.NORTH);
    JComboBox<String> input = new JComboBox<>(values); cell.add(input); form.add(cell); return input;
  }
  private JPanel formGrid() { JPanel g = new JPanel(new GridLayout(0,4,10,9)); g.setOpaque(false); return g; }
  private JPanel cardPanel(String title) {
    JPanel card=new JPanel(new BorderLayout(8,8));
    card.setBackground(Color.WHITE);
    card.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(BORDER),
        BorderFactory.createEmptyBorder(12, 14, 14, 14)));
    JLabel heading=new JLabel(title);
    heading.setForeground(NAVY);
    heading.setFont(heading.getFont().deriveFont(Font.BOLD, 14f));
    card.add(heading,BorderLayout.NORTH);
    return card;
  }
  private DefaultTableModel model(String... headers) { return new DefaultTableModel(headers,0) { public boolean isCellEditable(int r,int c){return false;} }; }
  private JTable table(DefaultTableModel m) {
    JTable t = new JTable(m);
    t.setRowHeight(32);
    t.setAutoCreateRowSorter(true);
    t.setFillsViewportHeight(true);
    t.setShowVerticalLines(false);
    t.setShowHorizontalLines(true);
    t.setGridColor(BORDER);
    t.setIntercellSpacing(new Dimension(0, 1));
    t.setSelectionBackground(new Color(221, 235, 248));
    t.setSelectionForeground(NAVY);
    t.setFont(new Font("Segoe UI", Font.PLAIN, 12));
    t.getTableHeader().setFont(new Font("Segoe UI", Font.BOLD, 12));
    t.getTableHeader().setBackground(new Color(239, 243, 247));
    t.getTableHeader().setForeground(NAVY);
    t.getTableHeader().setPreferredSize(new Dimension(0, 36));
    DefaultTableCellRenderer cells=new DefaultTableCellRenderer() {
      @Override public Component getTableCellRendererComponent(JTable table,Object value,boolean selected,
                                                                boolean focused,int row,int column) {
        Component cell=super.getTableCellRendererComponent(table,value,selected,focused,row,column);
        if(!selected)cell.setBackground(row%2==0?Color.WHITE:ROW_ALT);
        setBorder(BorderFactory.createEmptyBorder(0, 8, 0, 8));
        return cell;
      }
    };
    for(int column=0;column<t.getColumnCount();column++)t.getColumnModel().getColumn(column).setCellRenderer(cells);
    return t;
  }

  private JPanel clientsPanel() {
    JPanel p = page("Clientes", "Registro y mantenimiento mediante el servicio REST compartido con la base de datos.");
    JPanel body = new JPanel(new BorderLayout(12,12)); body.setOpaque(false);
    JPanel form = formGrid(); JComboBox<String> doc = combo(form,"Tipo documento","DNI","RUC","CE","PASAPORTE");
    JTextField number=field(form,"N° documento",""), names=field(form,"Nombres y apellidos",""), address=field(form,"Dirección",""), phone=field(form,"Teléfono",""), email=field(form,"Correo electrónico","" );
    JComboBox<String> role=combo(form,"Rol","remitente","destinatario");
    DefaultTableModel m=model("ID","Documento","Cliente","Teléfono","Dirección","Correo","Rol"); JTable t=table(m);
    JPanel formCard=cardPanel("Datos del cliente");formCard.add(form,BorderLayout.CENTER);
    JPanel tableCard=cardPanel("Directorio de clientes");
    JScrollPane tableScroll=new JScrollPane(t);tableScroll.setBorder(BorderFactory.createLineBorder(BORDER));
    tableCard.add(tableScroll,BorderLayout.CENTER);
    JLabel msg=new JLabel(" "); JPanel controls=new JPanel(new FlowLayout(FlowLayout.LEFT)); controls.setOpaque(false);
    JButton create=new JButton("Registrar"), update=new JButton("Guardar cambios"), consult=new JButton("Consultar seleccionado"), delete=new JButton("Eliminar seleccionado"), reload=new JButton("Actualizar lista");
    controls.add(create);controls.add(update);controls.add(consult);controls.add(delete);controls.add(reload);
    final java.util.List<Map<String,Object>> rows=new ArrayList<>();
    Runnable load=()->runAsync(()->{var data=request("GET","/clientes",null); rows.clear(); rows.addAll(asList(data)); SwingUtilities.invokeLater(()->{m.setRowCount(0); for(var c:rows)m.addRow(new Object[]{shortId(c),val(c,"tipo_documento")+" "+val(c,"numero_documento"),val(c,"nombres"),val(c,"telefono"),val(c,"direccion"),val(c,"correo"),val(c,"rol")});msg.setText("Clientes cargados: "+rows.size());});}, error -> msg.setText("No se pudieron cargar los clientes: " + error));
    create.addActionListener(e->{String validation=clientValidationError(String.valueOf(doc.getSelectedItem()),number.getText(),names.getText(),address.getText(),phone.getText(),email.getText(),String.valueOf(role.getSelectedItem()));if(validation!=null){showError(msg,"HTTP 400: "+validation);return;}Map<String,Object> d=clientPayload(doc,number,names,address,phone,email,role);runAsync(()->{Map<String,Object> response=asMap(request("POST","/clientes",d));SwingUtilities.invokeLater(()->{msg.setText("Cliente "+val(response,"estado")+" · UUID aleatorio: "+val(response,"id_cliente"));load.run();refreshShipmentClients.run();});});});
    update.addActionListener(e->{int r=t.getSelectedRow();if(r<0){showError(msg,"Selecciona un cliente de la tabla para actualizar.");return;}String validation=clientValidationError(String.valueOf(doc.getSelectedItem()),number.getText(),names.getText(),address.getText(),phone.getText(),email.getText(),String.valueOf(role.getSelectedItem()));if(validation!=null){showError(msg,"HTTP 400: "+validation);return;}var c=rows.get(t.convertRowIndexToModel(r));Map<String,Object>d=clientPayload(doc,number,names,address,phone,email,role);runAsync(()->{Map<String,Object> response=asMap(request("PUT","/clientes/"+enc(idOf(c)),d));SwingUtilities.invokeLater(()->{msg.setText("Cliente "+val(response,"estado")+": "+val(response,"id_cliente"));load.run();});});});
    consult.addActionListener(e->{int r=t.getSelectedRow();if(r<0){showError(msg,"Selecciona un cliente de la tabla para consultar.");return;}var c=rows.get(t.convertRowIndexToModel(r));runAsync(()->{var result=asMap(request("GET","/clientes/"+enc(idOf(c)),null));SwingUtilities.invokeLater(()->{doc.setSelectedItem(val(result,"tipo_documento"));number.setText(val(result,"numero_documento"));names.setText(val(result,"nombres"));address.setText(val(result,"direccion"));phone.setText(val(result,"telefono"));email.setText(val(result,"correo"));role.setSelectedItem(val(result,"rol"));msg.setText("Datos del cliente consultados.");});});});
    delete.addActionListener(e->{int r=t.getSelectedRow();if(r<0){showError(msg,"Selecciona un cliente de la tabla para eliminar.");return;}var c=rows.get(t.convertRowIndexToModel(r));if(confirm("¿Eliminar al cliente seleccionado?"))runAsync(()->{request("DELETE","/clientes/"+enc(idOf(c)),null);SwingUtilities.invokeLater(()->{msg.setText("Cliente eliminado.");load.run();});});});
    t.getSelectionModel().addListSelectionListener(e->{if(e.getValueIsAdjusting()||t.getSelectedRow()<0)return;var c=rows.get(t.convertRowIndexToModel(t.getSelectedRow()));doc.setSelectedItem(val(c,"tipo_documento"));number.setText(val(c,"numero_documento"));names.setText(val(c,"nombres"));address.setText(val(c,"direccion"));phone.setText(val(c,"telefono"));email.setText(val(c,"correo"));role.setSelectedItem(val(c,"rol"));});
    controls.setBorder(BorderFactory.createEmptyBorder(2, 0, 0, 0));
    reload.addActionListener(e->load.run()); body.add(formCard,BorderLayout.NORTH);body.add(tableCard,BorderLayout.CENTER);body.add(controls,BorderLayout.SOUTH);p.add(body,BorderLayout.CENTER);p.add(msg,BorderLayout.SOUTH);load.run();return p;
  }

  private static Map<String,Object> clientPayload(JComboBox<String> documentType,JTextField number,JTextField names,
                                                   JTextField address,JTextField phone,JTextField email,JComboBox<String> role) {
    return map("tipo_documento",documentType.getSelectedItem(),"numero_documento",number.getText().trim().toUpperCase(Locale.ROOT),
        "nombres",names.getText().trim().replaceAll("\\s+"," "),"direccion",address.getText().trim(),
        "telefono",phone.getText().trim(),"correo",email.getText().trim(),"rol",role.getSelectedItem());
  }

  private static String clientValidationError(String type,String number,String names,String address,String phone,String email,String role) {
    String documentType=type.trim().toUpperCase(Locale.ROOT),documentNumber=number.trim().toUpperCase(Locale.ROOT);
    String normalizedNames=names.trim().replaceAll("\\s+"," "),normalizedAddress=address.trim();
    if(!Set.of("DNI","RUC","CE","PASAPORTE").contains(documentType))return "tipo_documento debe ser DNI, RUC, CE o pasaporte.";
    if(documentNumber.length()<7||documentNumber.length()>12)return "numero_documento debe tener entre 7 y 12 caracteres.";
    boolean validDocument=switch(documentType){
      case "DNI"->documentNumber.matches("\\d{8}")&&!documentNumber.startsWith("00")&&!documentNumber.matches("(\\d)\\1{7}");
      case "RUC"->isValidRuc(documentNumber);
      case "CE"->documentNumber.matches("[A-Z0-9]{9,12}");
      case "PASAPORTE"->documentNumber.matches("[A-Z0-9]{7,12}");
      default->false;
    };
    if(!validDocument||hasObviousDigitSequence(documentNumber))return "numero_documento no cumple las reglas del tipo_documento seleccionado.";
    String namePattern="^(?=.* )(?!.*(?:^| )[A-Za-zÁÉÍÓÚÜÑáéíóúüñ](?: |$))(?!.*(?iu:([A-Za-zÁÉÍÓÚÜÑáéíóúüñ])\\1{3,}))[A-Za-zÁÉÍÓÚÜÑáéíóúüñ]+(?:[-'][A-Za-zÁÉÍÓÚÜÑáéíóúüñ]+)*(?: [A-Za-zÁÉÍÓÚÜÑáéíóúüñ]+(?:[-'][A-Za-zÁÉÍÓÚÜÑáéíóúüñ]+)*)+$";
    if(normalizedNames.length()<2||normalizedNames.length()>100||!normalizedNames.matches(namePattern))
      return "nombres debe incluir al menos dos nombres válidos (entre 2 y 100 caracteres).";
    String addressPattern="^(?=.*\\p{L})(?=.*(?:\\p{N}|(?iu:(?:^|\\s)(?:s/n|mz|lt)(?:\\s|$))))(?!.*(?iu:(\\p{L})\\1{6,}))(?!.*(?iu:(?<!\\p{L})(?:asdf|test|ninguna|no\\s+tiene)(?!\\p{L})))[\\p{L}\\p{M}\\p{N} #.,/°-]+$";
    if(normalizedAddress.length()<8||normalizedAddress.length()>200||!normalizedAddress.matches(addressPattern))
      return "direccion debe tener entre 8 y 200 caracteres, incluir letras y números o referencias S/N, Mz o Lt, y no contener texto de prueba.";
    if(phone.trim().length()>30)return "telefono no puede superar 30 caracteres.";
    String normalizedEmail=email.trim();
    if(normalizedEmail.length()>254)return "correo no puede superar 254 caracteres.";
    if(!normalizedEmail.isEmpty()&&!normalizedEmail.matches("^(?!.*\\.\\.)(?!.*,)[^\\s@]{1,64}@[\\w-]+(?:\\.[\\w-]+)*\\.[A-Za-z]{2,}$"))
      return "correo debe tener un formato válido, sin espacios, comas ni puntos dobles.";
    if(!Set.of("remitente","destinatario").contains(role))return "rol debe ser remitente o destinatario.";
    return null;
  }

  private static boolean isValidRuc(String value) {
    if(!value.matches("(10|15|17|20)\\d{9}"))return false;
    int[] weights={5,4,3,2,7,6,5,4,3,2};int sum=0;
    for(int i=0;i<weights.length;i++)sum+=Character.digit(value.charAt(i),10)*weights[i];
    return Character.digit(value.charAt(10),10)==(11-(sum%11))%10;
  }

  private static boolean hasObviousDigitSequence(String value) {
    if(!value.matches("\\d{8,}"))return false;
    boolean ascending=true,descending=true;
    for(int i=1;i<value.length();i++){
      int previous=Character.digit(value.charAt(i-1),10),current=Character.digit(value.charAt(i),10);
      ascending&=(current-previous+10)%10==1;descending&=(previous-current+10)%10==1;
    }
    boolean repeated=false;
    for(int period=1;period<=2;period++)if(value.length()>period){
      boolean matches=true;for(int i=period;i<value.length();i++)if(value.charAt(i)!=value.charAt(i%period)){matches=false;break;}
      repeated|=matches;
    }
    return ascending||descending||repeated;
  }

  private JPanel shipmentsPanel() {
    JPanel p=page("Envíos y simulador", "Registro de paquetes y validación previa a su envío.");
    JPanel content=new JPanel();content.setOpaque(false);content.setLayout(new BoxLayout(content,BoxLayout.Y_AXIS));
    JButton reload=new JButton("Actualizar lista (GET)"); JPanel title=new JPanel(new BorderLayout());title.setOpaque(false);title.add(new JLabel("REGISTRO Y SIMULACIÓN DE PAQUETES"),BorderLayout.WEST);title.add(reload,BorderLayout.EAST);content.add(title);content.add(Box.createVerticalStrut(8));
    JPanel rules=new JPanel(new FlowLayout(FlowLayout.LEFT,16,8));rules.setBackground(Color.WHITE);rules.setBorder(BorderFactory.createTitledBorder("Reglas de despacho y simulación"));
    rules.add(new JLabel("Peso máximo permitido (kg): 30"));rules.add(new JLabel("Direcciones: letras y números; sugerencias locales"));JLabel clientCount=new JLabel("Clientes cargados: 0");clientCount.setForeground(new Color(30,110,80));rules.add(clientCount);content.add(rules);content.add(Box.createVerticalStrut(8));
    DefaultComboBoxModel<String> senderModel=new DefaultComboBoxModel<>(), recipientModel=new DefaultComboBoxModel<>();
    JComboBox<String> senders=new JComboBox<>(senderModel), recipients=new JComboBox<>(recipientModel);JTextField senderSearch=new JTextField(),recipientSearch=new JTextField();
    final List<Map<String,Object>> clientRows=new ArrayList<>();
    JPanel people=new JPanel(new GridLayout(0,2,12,6));people.setBackground(Color.WHITE);people.setBorder(BorderFactory.createTitledBorder("Buscador de remitente y destinatario"));
    people.add(labeled("Buscar remitente (nombre, DNI/RUC o UUID)",senderSearch));people.add(labeled("Buscar destinatario (nombre, DNI/RUC o UUID)",recipientSearch));people.add(senders);people.add(recipients);content.add(people);content.add(Box.createVerticalStrut(8));
    JPanel form=new JPanel(new GridLayout(0,4,10,8));form.setOpaque(false);
    JComboBox<String> line=combo(form,"Línea de negocio","Personal","Empresarial","Encomienda","Filatelia");
    JTextField senderId=field(form,"UUID remitente",""),recipientId=field(form,"UUID destinatario","");
    JLabel originError=inlineErrorLabel(),destinationError=inlineErrorLabel();
    JTextField origin=fieldWithError(form,"Origen","",originError),destination=fieldWithError(form,"Destino","",destinationError);
    JTextField weight=field(form,"Peso paquete (kg)","1.5"),description=field(form,"Contenido / Descripción","");
    senderId.setEditable(false);recipientId.setEditable(false);
    List<String> addressSuggestions=new ArrayList<>();
    installAddressAutocomplete(origin,addressSuggestions);installAddressAutocomplete(destination,addressSuggestions);
    origin.setToolTipText("Escribe para sugerir direcciones de clientes existentes. Incluye letras y números.");
    destination.setToolTipText("Escribe para sugerir direcciones de clientes existentes. Incluye letras y números.");
    senders.addActionListener(e->senderId.setText(selectedClientId(senders.getSelectedItem(),clientRows)));
    recipients.addActionListener(e->recipientId.setText(selectedClientId(recipients.getSelectedItem(),clientRows)));
    content.add(form);
    JPanel actions=new JPanel(new FlowLayout(FlowLayout.LEFT));actions.setOpaque(false);JButton add=new JButton("Subir envío (POST)"),consult=new JButton("Consultar seleccionado (GET)"),simulate=new JButton("Simular envío");add.setBackground(new Color(35,100,160));add.setForeground(Color.WHITE);actions.add(add);actions.add(consult);actions.add(simulate);content.add(actions);
    DefaultTableModel m=model("ID","Línea","Origen","Destino","Peso","Contenido","Estado");JTable t=table(m);JLabel msg=new JLabel(" ");final List<Map<String,Object>> rows=new ArrayList<>();Map<String,Object> lastSubmittedShipment=new LinkedHashMap<>();
    JPanel tableBox=new JPanel(new BorderLayout(4,4));tableBox.setOpaque(false);tableBox.setBorder(BorderFactory.createEmptyBorder(8,0,0,0));tableBox.add(new JLabel("Envíos registrados"),BorderLayout.NORTH);tableBox.add(new JScrollPane(t),BorderLayout.CENTER);content.add(tableBox);
    Runnable loadClients=()->runAsync(()->{
      var result=asList(request("GET","/clientes",null));clientRows.clear();clientRows.addAll(result);
      List<String> savedAddresses=new ArrayList<>();
      for(var client:result){String address=val(client,"direccion").trim();if(!address.isBlank()&&!savedAddresses.contains(address))savedAddresses.add(address);}
      SwingUtilities.invokeLater(()->{
        addressSuggestions.clear();addressSuggestions.addAll(savedAddresses);
        populateClientChoices(senderModel,clientRows,"remitente",senderSearch.getText());
        populateClientChoices(recipientModel,clientRows,"destinatario",recipientSearch.getText());
        clientCount.setText("Clientes cargados: "+clientRows.size());
      });
    },error->msg.setText("No se pudieron cargar los clientes para los envíos: "+error));
    refreshShipmentClients=loadClients;
    senderSearch.getDocument().addDocumentListener(filterListener(()->populateClientChoices(senderModel,clientRows,"remitente",senderSearch.getText())));
    recipientSearch.getDocument().addDocumentListener(filterListener(()->populateClientChoices(recipientModel,clientRows,"destinatario",recipientSearch.getText())));
    Runnable load=()->runAsync(()->{var result=request("GET","/envios",null);rows.clear();rows.addAll(asList(result));SwingUtilities.invokeLater(()->{m.setRowCount(0);for(var x:rows)m.addRow(new Object[]{shortId(x),val(x,"linea_negocio"),val(x,"origen"),val(x,"destino"),val(x,"peso_kg"),val(x,"contenido"),val(x,"estado")});msg.setText("Envíos cargados: "+rows.size());});},error->msg.setText(error));
    boolean[] addressValidationStarted={false};
    java.util.function.BooleanSupplier validateAddresses=()->{
      String originMessage=addressError(origin.getText()),destinationMessage=addressError(destination.getText());
      originError.setText(originMessage==null?" ":originMessage);destinationError.setText(destinationMessage==null?" ":destinationMessage);
      return originMessage==null&&destinationMessage==null;
    };
    Runnable refreshAddressErrors=()->{if(addressValidationStarted[0])validateAddresses.getAsBoolean();};
    origin.getDocument().addDocumentListener(filterListener(refreshAddressErrors));
    destination.getDocument().addDocumentListener(filterListener(refreshAddressErrors));
    java.util.function.BooleanSupplier validateText=()->{
      addressValidationStarted[0]=true;
      if(!validateAddresses.getAsBoolean()){msg.setText("Corrige las direcciones marcadas en rojo.");return false;}
      if(description.getText().trim().isBlank()||description.getText().trim().length()>500||!plausibleText(description.getText(),5)||containsGarbageText(description.getText())){shipmentValidationError(msg,"Contenido inválido; debe tener entre 1 y 500 caracteres e indicar el contenido del paquete.");return false;}
      return true;
    };
    java.util.function.BooleanSupplier validate=()->{try{double kg=parseWeight(weight.getText());if(!Double.isFinite(kg))throw new IllegalArgumentException("El peso debe ser numérico.");if(kg<0.001||kg>30)throw new IllegalArgumentException("El peso debe ser al menos 0.001 kg y no superar 30 kg.");if(senderId.getText().isBlank()||recipientId.getText().isBlank())throw new IllegalArgumentException("Selecciona remitente y destinatario.");if(!isCanonicalUuid(senderId.getText())||!isCanonicalUuid(recipientId.getText()))throw new IllegalArgumentException("Selecciona UUID válidos.");if(senderId.getText().equals(recipientId.getText()))throw new IllegalArgumentException("Remitente y destinatario deben ser distintos.");msg.setText("Reglas locales correctas.");return true;}catch(Exception ex){shipmentValidationError(msg,ex.getMessage());return false;}};
    simulate.addActionListener(e->{if(validateText.getAsBoolean()&&validate.getAsBoolean())JOptionPane.showMessageDialog(frame,"El paquete cumple las reglas de formato y está listo para enviarse al backend.","Simulación",JOptionPane.INFORMATION_MESSAGE);});
    add.addActionListener(e->{
      if(!validateText.getAsBoolean()||!validate.getAsBoolean())return;
      double kilograms=parseWeight(weight.getText());
      Map<String,Object> payload=map("id_remitente",senderId.getText().trim(),"id_destinatario",recipientId.getText().trim(),
          "origen",normalizeAddress(origin.getText()),"destino",normalizeAddress(destination.getText()),
          "peso_kg",kilograms,"contenido",description.getText().trim(),"linea_negocio",line.getSelectedItem());
      if(isDuplicateShipment(lastSubmittedShipment,payload)||rows.stream().anyMatch(existing->isDuplicateShipment(existing,payload))){
        showError(msg,"Ya existe un envío con los mismos datos. Cambia algún dato antes de volver a registrarlo.");return;
      }
      add.setEnabled(false);
      runAsync(()->{
        Map<String,Object> created=asMap(request("POST","/envios",payload));String shipmentId=requiredValue(created,"id_envio");
        SwingUtilities.invokeLater(()->{
          lastSubmittedShipment.clear();lastSubmittedShipment.putAll(payload);
          msg.setText("Envío registrado · UUID aleatorio: "+shipmentId);add.setEnabled(true);load.run();
        });
      },error->add.setEnabled(true));
    });
    consult.addActionListener(e->{int selectedRow=t.getSelectedRow();if(selectedRow<0){showError(msg,"Selecciona un envío de la tabla para consultar.");return;}Map<String,Object> selectedShipment=rows.get(t.convertRowIndexToModel(selectedRow));String id=idOf(selectedShipment);runAsync(()->{Map<String,Object> details=asMap(request("GET","/envios/"+enc(id),null));SwingUtilities.invokeLater(()->{origin.setText(val(details,"origen"));destination.setText(val(details,"destino"));weight.setText(val(details,"peso_kg"));description.setText(val(details,"contenido"));line.setSelectedItem(val(details,"linea_negocio"));senderId.setText(val(details,"id_remitente"));recipientId.setText(val(details,"id_destinatario"));msg.setText("Envío consultado: "+id);});});});
    reload.addActionListener(e->{loadClients.run();load.run();});
    JScrollPane scroll=new JScrollPane(content);scroll.setBorder(null);scroll.getVerticalScrollBar().setUnitIncrement(16);p.add(scroll,BorderLayout.CENTER);p.add(msg,BorderLayout.SOUTH);loadClients.run();load.run();return p;
  }

  private static JPanel labeled(String label,JComponent input){JPanel p=new JPanel(new BorderLayout(3,4));p.setOpaque(false);p.add(new JLabel(label),BorderLayout.NORTH);p.add(input,BorderLayout.CENTER);return p;}
  private static String selectedClientId(Object choice,List<Map<String,Object>> clients){if(choice==null)return "";String value=String.valueOf(choice);for(var c:clients){String label=clientLabel(c);if(label.equals(value))return idOf(c);}return "";}
  private static boolean isCanonicalUuid(String value){if(value==null)return false;String normalized=value.trim();try{return UUID.fromString(normalized).toString().equalsIgnoreCase(normalized);}catch(IllegalArgumentException ex){return false;}}
  private void shipmentValidationError(JLabel status,String reason){showError(status,"HTTP 400: "+reason);}
  private void showError(JLabel status,String text){if(status!=null)status.setText(text);message(text);}
  private static String normalizeAddress(String value){
    if(value==null)return "";
    return value.trim()
      .replaceAll("\\s*,\\s*",", ").replaceAll("\\s+"," ").trim();
  }
  private static String canonicalAddress(String value){
    return normalizeAddress(value)
      .replaceAll("(?iu)\\bAv\\.(?=\\s|,|$)|\\bAv\\b","Avenida")
      .replaceAll("(?iu)\\bJr\\.(?=\\s|,|$)|\\bJr\\b","Jirón")
      .replaceAll("(?iu)\\bMz\\.(?=\\s|,|$)|\\bMz\\b","Manzana")
      .replaceAll("(?iu)\\bLt\\.(?=\\s|,|$)|\\bLt\\b","Lote")
      .replaceAll("(?iu)\\bDpto\\.(?=\\s|,|$)|\\bDpto\\b","Departamento");
  }
  private static boolean isDuplicateShipment(Map<String,Object> existing,Map<String,Object> candidate){
    Object existingWeight=existing.get("peso_kg"),candidateWeight=candidate.get("peso_kg");
    if(!(existingWeight instanceof Number oldNumber)||!(candidateWeight instanceof Number newNumber))return false;
    return val(existing,"id_remitente").equals(val(candidate,"id_remitente"))
        &&val(existing,"id_destinatario").equals(val(candidate,"id_destinatario"))
        &&Double.compare(oldNumber.doubleValue(),newNumber.doubleValue())==0
        &&val(existing,"contenido").equals(val(candidate,"contenido"))
        &&val(existing,"linea_negocio").equals(val(candidate,"linea_negocio"))
        &&canonicalAddress(val(existing,"origen")).equals(canonicalAddress(val(candidate,"origen")))
        &&canonicalAddress(val(existing,"destino")).equals(canonicalAddress(val(candidate,"destino")));
  }
  private static boolean containsGarbageText(String value){return value.matches("(?iu).*(\\basdf\\b|\\bqwerty\\b|\\bno\\s+s[eé]\\b|\\ben\\s+la\\s+esquina\\b|\\btest\\b|\\bprueba\\b).*");}
  private static String addressError(String address){
    String normalized=address==null?"":address.trim();
    if(normalized.isEmpty())return "La dirección es obligatoria.";
    if(normalized.length()<8)return "Ingresa al menos 8 caracteres.";
    if(normalized.length()>150)return "No puede superar 150 caracteres.";
    if(!normalized.matches("(?s)(?=.*\\p{L})(?=.*\\p{N})[\\p{L}\\p{M}\\p{N}\\s.,#/'()°º-]+"))
      return "Incluye letras y números (dirección y numeración).";
    return null;
  }

  private static void installAddressAutocomplete(JTextField field,List<String> addresses){
    JPopupMenu suggestions=new JPopupMenu();boolean[] selecting={false};
    Runnable update=()->{
      if(selecting[0])return;
      String input=field.getText().trim(),query=input.toLowerCase(Locale.ROOT);
      if(query.length()<3||!field.isShowing()){suggestions.setVisible(false);return;}
      List<String> matches=addresses.stream()
          .filter(address->address.toLowerCase(Locale.ROOT).contains(query)&&!address.equalsIgnoreCase(input))
          .limit(6).toList();
      suggestions.setVisible(false);suggestions.removeAll();
      for(String address:matches){
        JMenuItem choice=new JMenuItem(address);
        choice.addActionListener(event->{selecting[0]=true;suggestions.setVisible(false);field.setText(address);selecting[0]=false;});
        suggestions.add(choice);
      }
      if(!matches.isEmpty())suggestions.show(field,0,field.getHeight());
    };
    field.getDocument().addDocumentListener(filterListener(update));
    field.addActionListener(event->suggestions.setVisible(false));
  }
  private static boolean plausibleText(String value,int minLength){
    if(value==null)return false;
    String normalized=value.trim().replaceAll("\\s+"," ");
    if(normalized.length()<minLength||!normalized.matches("[\\p{L}\\p{M}\\p{N}\\s.,#/'()\\-]+"))return false;
    String letters=normalized.replaceAll("[^\\p{L}]","").toLowerCase(Locale.ROOT);
    if(letters.length()<3||!letters.matches("(?s).*[aeiouáéíóúü].*"))return false;
    for(String word:normalized.split("[^\\p{L}]+"))if(word.length()>=4&&hasRepeatedPattern(word.toLowerCase(Locale.ROOT)))return false;
    return true;
  }
  private static boolean hasRepeatedPattern(String value){
    if(value.matches(".*(.)\\1{2,}.*"))return true;
    for(int length=1;length<=3&&length*2<=value.length();length++)if(value.length()%length==0&&value.substring(0,length).repeat(value.length()/length).equals(value))return true;
    return false;
  }
  private static String clientLabel(Map<String,Object> c){return val(c,"nombres")+" ("+val(c,"numero_documento")+") ["+shortId(c)+"]";}
  private static void populateClientChoices(DefaultComboBoxModel<String> model,List<Map<String,Object>> clients,String role,String filter){String previous=(String)model.getSelectedItem();model.removeAllElements();String q=filter==null?"":filter.trim().toLowerCase(Locale.ROOT);for(var c:clients){if(!role.equalsIgnoreCase(val(c,"rol")))continue;String label=clientLabel(c);if(q.isEmpty()||label.toLowerCase(Locale.ROOT).contains(q)||idOf(c).toLowerCase(Locale.ROOT).contains(q))model.addElement(label);}for(int i=0;i<model.getSize();i++)if(Objects.equals(previous,model.getElementAt(i))){model.setSelectedItem(previous);break;}}
  private static javax.swing.event.DocumentListener filterListener(Runnable action){return new javax.swing.event.DocumentListener(){public void insertUpdate(javax.swing.event.DocumentEvent e){action.run();}public void removeUpdate(javax.swing.event.DocumentEvent e){action.run();}public void changedUpdate(javax.swing.event.DocumentEvent e){action.run();}};}

  private JPanel ratesPanel() {
    JPanel p=page("Calculadora de tarifa", "Cotiza el envío, simula ida y vuelta y prepara la boleta de servicio.");
    JPanel content=new JPanel();content.setOpaque(false);content.setLayout(new BoxLayout(content,BoxLayout.Y_AXIS));
    JPanel top=new JPanel(new BorderLayout());top.setOpaque(false);JLabel kicker=new JLabel("COTIZADOR, IDA/VUELTA Y BOLETA");kicker.setForeground(new Color(87,100,112));JButton reload=new JButton("Actualizar lista (GET)");top.add(kicker,BorderLayout.WEST);top.add(reload,BorderLayout.EAST);content.add(top);content.add(Box.createVerticalStrut(8));
    DefaultComboBoxModel<String> shipmentModel=new DefaultComboBoxModel<>();JComboBox<String> shipments=new JComboBox<>(shipmentModel);JLabel pending=new JLabel("0 pendientes");
    JPanel selection=new JPanel(new BorderLayout(12,6));selection.setBackground(Color.WHITE);selection.setBorder(BorderFactory.createTitledBorder("Selección y simulación de ambos lados"));
    JPanel selector=new JPanel(new BorderLayout(4,4));selector.setOpaque(false);selector.add(new JLabel("Seleccionar envío (pendientes o cotizados)"),BorderLayout.NORTH);selector.add(shipments,BorderLayout.CENTER);selection.add(selector,BorderLayout.CENTER);
    JPanel selectActions=new JPanel(new FlowLayout(FlowLayout.RIGHT));selectActions.setOpaque(false);selectActions.add(pending);selection.add(selectActions,BorderLayout.EAST);content.add(selection);content.add(Box.createVerticalStrut(10));
    JPanel form=new JPanel(new GridLayout(0,4,10,8));form.setOpaque(false);JTextField business=field(form,"Línea de negocio",""),weight=field(form,"Peso del paquete (kg)",""),origin=field(form,"Origen",""),destination=field(form,"Destino","");for(JTextField value:List.of(business,weight,origin,destination))value.setEditable(false);
    JComboBox<String> service=combo(form,"Tipo de servicio","Estándar","Exprés","Carga");content.add(form);
    JButton calculate=new JButton("Calcular y aplicar tarifa");JPanel controls=new JPanel(new FlowLayout(FlowLayout.LEFT));controls.setOpaque(false);controls.add(calculate);content.add(controls);content.add(Box.createVerticalStrut(8));
    JLabel validity=new JLabel("Selecciona un envío"),subtotal=new JLabel("Tarifa base: -"),surcharges=new JLabel("Recargos: -"),vat=new JLabel("IGV: -"),total=new JLabel("Tarifa total: -");
    JPanel result=new JPanel(new FlowLayout(FlowLayout.LEFT,14,8));result.setBackground(Color.WHITE);result.setBorder(BorderFactory.createTitledBorder("Desglose devuelto por el servicio"));for(JLabel label:List.of(validity,subtotal,surcharges,vat,total))result.add(label);content.add(result);content.add(Box.createVerticalStrut(8));
    DefaultTableModel model=model("Código","Destino","Peso","Estado","Tarifa");JTable table=table(model);JLabel msg=new JLabel(" ");
    JPanel tablePanel=new JPanel(new BorderLayout(5,5));tablePanel.setOpaque(false);tablePanel.add(new JLabel("Envíos disponibles para cotizar"),BorderLayout.NORTH);tablePanel.add(new JScrollPane(table),BorderLayout.CENTER);content.add(tablePanel);
    List<Map<String,Object>> rows=new ArrayList<>();
    Runnable updateSelection=()->{Object selected=shipments.getSelectedItem();if(selected==null){business.setText("");weight.setText("");origin.setText("");destination.setText("");return;}String label=String.valueOf(selected);for(var shipment:rows)if(shipmentLabel(shipment).equals(label)){business.setText(val(shipment,"linea_negocio"));weight.setText(val(shipment,"peso_kg"));origin.setText(val(shipment,"origen"));destination.setText(val(shipment,"destino"));break;}};
    shipments.addActionListener(e->updateSelection.run());table.getSelectionModel().addListSelectionListener(e->{if(!e.getValueIsAdjusting()&&table.getSelectedRow()>=0){int row=table.convertRowIndexToModel(table.getSelectedRow());if(row<rows.size()){String id=idOf(rows.get(row));for(int i=0;i<shipmentModel.getSize();i++)if(shipmentModel.getElementAt(i).startsWith(id)){shipments.setSelectedIndex(i);break;}}}});
    Runnable load=()->runAsync(()->{var response=request("GET","/envios",null);rows.clear();rows.addAll(asList(response));for(var item:rows)restoreQuote(item);SwingUtilities.invokeLater(()->{model.setRowCount(0);shipmentModel.removeAllElements();int count=0;for(var item:rows){String id=idOf(item),state=val(item,"estado");QuoteData quote=QUOTES.get(id);if(quote==null)count++;model.addRow(new Object[]{id,val(item,"destino"),val(item,"peso_kg")+" kg",state,quote==null?"Pendiente":money(quote.total(),quote.currency())});shipmentModel.addElement(shipmentLabel(item));}pending.setText(count+" pendientes");updateSelection.run();msg.setText("Envíos cargados: "+rows.size());});},error->msg.setText("No se pudieron cargar los envíos: "+error));
    calculate.addActionListener(e->{Object chosen=shipments.getSelectedItem();if(chosen==null){showError(msg,"Selecciona un envío antes de calcular la tarifa.");return;}Map<String,Object> selectedShipment=null;for(var item:rows)if(shipmentLabel(item).equals(String.valueOf(chosen))){selectedShipment=item;break;}if(selectedShipment==null){showError(msg,"Actualiza la lista y vuelve a seleccionar el envío.");return;}double kg;try{kg=parseWeight(val(selectedShipment,"peso_kg"));if(!Double.isFinite(kg)||kg<=0)throw new IllegalArgumentException("peso no positivo");if(val(selectedShipment,"linea_negocio").isBlank()||val(selectedShipment,"origen").isBlank()||val(selectedShipment,"destino").isBlank())throw new IllegalArgumentException("campo faltante");}catch(Exception ex){showError(msg,"HTTP 400: Datos inválidos (peso no positivo o campo faltante).");return;}String serviceType=String.valueOf(service.getSelectedItem());Map<String,Object> payload=map("linea_negocio",val(selectedShipment,"linea_negocio"),"peso_kg",kg,"origen",val(selectedShipment,"origen"),"destino",val(selectedShipment,"destino"),"tipo_servicio",serviceType);String id=idOf(selectedShipment);calculate.setEnabled(false);validity.setText("Consultando POST /tarifas/calculos…");msg.setText("El servicio está calculando y guardando el desglose de tarifa.");Map<String,Object> shipmentForQuote=selectedShipment;runAsync(()->{Object response=request("POST","/tarifas/calculos",payload);Map<String,Object> breakdown=asMap(response);QuoteData quote=new QuoteData(numberValue(breakdown,"tarifa_base"),numberValue(breakdown,"recargos"),numberValue(breakdown,"igv"),numberValue(breakdown,"tarifa_total"),requiredValue(breakdown,"moneda"),val(shipmentForQuote,"linea_negocio"),serviceType,kg,val(shipmentForQuote,"origen"),val(shipmentForQuote,"destino"),java.time.LocalDate.now().toString());Map<String,Object> persistence=map("servicio",serviceType,"tarifa_base",quote.base(),"recargos",quote.surcharges(),"igv",quote.vat(),"tarifa_total",quote.total(),"moneda",quote.currency(),"fecha_cotizacion",java.time.Instant.now().toString());request("PUT","/envios/"+enc(id)+"/tarifa",persistence);saveQuote(id,quote);SwingUtilities.invokeLater(()->{validity.setText("Tarifa calculada, aplicada y guardada en el envío");validity.setForeground(new Color(30,110,80));subtotal.setText("Tarifa base: "+money(quote.base(),quote.currency()));surcharges.setText("Recargos: "+money(quote.surcharges(),quote.currency()));vat.setText("IGV: "+money(quote.vat(),quote.currency()));total.setText("Tarifa total: "+money(quote.total(),quote.currency()));int index=rows.indexOf(shipmentForQuote);if(index>=0)model.setValueAt(money(quote.total(),quote.currency()),index,4);for(Runnable refresh:RECEIPT_REFRESHERS)refresh.run();int pendingCount=0;for(var item:rows)if(!QUOTES.containsKey(idOf(item)))pendingCount++;pending.setText(pendingCount+" pendientes");msg.setText("Tarifa y boleta guardadas en el backend. Ya puedes registrar el pago y continuar a la Guía.");calculate.setEnabled(true);});},error->{validity.setText("No se pudo calcular y guardar la tarifa");validity.setForeground(Color.RED);msg.setText(friendlyTariffError(error));calculate.setEnabled(true);});});
    refreshRates=load;reload.addActionListener(e->load.run());JScrollPane scroll=new JScrollPane(content);scroll.setBorder(null);scroll.getVerticalScrollBar().setUnitIncrement(16);p.add(scroll,BorderLayout.CENTER);p.add(msg,BorderLayout.SOUTH);load.run();return p;
  }

  private static String shipmentLabel(Map<String,Object> item){return idOf(item)+" · "+val(item,"peso_kg")+" kg · "+val(item,"destino")+" ["+val(item,"estado")+"]";}

  private JPanel cobrosPanel(){
    JPanel p=page("Servicio RegistrarCobro","Registra y consulta el estado de los pagos de un envío mediante el servicio de Cobros.");
    JPanel content=new JPanel();content.setOpaque(false);content.setLayout(new BoxLayout(content,BoxLayout.Y_AXIS));
    JPanel selection=new JPanel(new BorderLayout(8,6));selection.setBackground(Color.WHITE);selection.setBorder(BorderFactory.createTitledBorder("Envío asociado al cobro"));JComboBox<String> shipmentsBox=new JComboBox<>();JButton reload=new JButton("Actualizar envíos (GET)");selection.add(shipmentsBox,BorderLayout.CENTER);selection.add(reload,BorderLayout.EAST);content.add(selection);content.add(Box.createVerticalStrut(8));
    JPanel form=new JPanel(new GridLayout(0,2,10,8));form.setBackground(Color.WHITE);form.setBorder(BorderFactory.createTitledBorder("Entrada · POST /cobros"));JTextField shipmentId= new JTextField(),amount=new JTextField(),currency=new JTextField();JComboBox<String> method= new JComboBox<>(new String[]{"efectivo","tarjeta","transferencia"});JTextField reference=new JTextField();shipmentId.setEditable(false);amount.setEditable(false);currency.setEditable(false);form.add(labeled("id_envio (UUID obligatorio)",shipmentId));form.add(labeled("monto de tarifa aplicada",amount));form.add(labeled("moneda de tarifa aplicada",currency));form.add(labeled("medio_pago",method));form.add(labeled("referencia_operacion (requerida en pagos digitales)",reference));content.add(form);content.add(Box.createVerticalStrut(8));
    JPanel actions=new JPanel(new FlowLayout(FlowLayout.LEFT));actions.setOpaque(false);JButton register=new JButton("Registrar cobro (POST)"),consult=new JButton("Consultar cobro (GET)"),continueGuide=new JButton("Continuar a Guía");JTextField cobroId=new JTextField(22);actions.add(register);actions.add(new JLabel("id_cobro:"));actions.add(cobroId);actions.add(consult);actions.add(continueGuide);content.add(actions);continueGuide.setEnabled(false);
    JPanel result=new JPanel(new GridLayout(0,1,5,5));result.setBackground(Color.WHITE);result.setBorder(BorderFactory.createTitledBorder("Salida del servicio"));JLabel resultId=new JLabel("id_cobro: —"),resultState=new JLabel("estado_pago: —"),resultDate=new JLabel("fecha_hora: —");result.add(resultId);result.add(resultState);result.add(resultDate);content.add(result);
    JLabel status=new JLabel("Selecciona un envío para preparar el registro.");content.add(Box.createVerticalStrut(8));content.add(status);
    List<Map<String,Object>> shipmentRows=new ArrayList<>();
    Runnable updateSelection=()->{
      Object selected=shipmentsBox.getSelectedItem();Map<String,Object> shipment=null;
      if(selected!=null)for(var item:shipmentRows)if(shipmentLabel(item).equals(String.valueOf(selected))){shipment=item;break;}
      if(shipment==null){shipmentId.setText("");amount.setText("");currency.setText("");cobroId.setText("");resultId.setText("id_cobro: —");resultState.setText("estado_pago: —");resultDate.setText("fecha_hora: —");register.setEnabled(false);continueGuide.setEnabled(false);return;}
      String id=idOf(shipment);shipmentId.setText(id);QuoteData quote=loadQuote(id);
      if(quote!=null){amount.setText(String.format(Locale.US,"%.2f",quote.total()));currency.setText(quote.currency());}
      else{amount.setText("");currency.setText("");}
      PaymentData payment=loadPayment(id);cobroId.setText(payment==null?"":payment.id());
      resultId.setText("id_cobro: "+(payment==null?"—":payment.id()));resultState.setText("estado_pago: "+(payment==null?"—":payment.status()));
      resultState.setForeground(payment!=null&&payment.approved()?new Color(30,110,80):payment==null?Color.BLACK:Color.RED);
      resultDate.setText("fecha_hora: "+(payment==null||payment.date()==null?"—":payment.date()));
      register.setEnabled(quote!=null&&(payment==null||!payment.approved()));
      continueGuide.setEnabled(payment!=null&&payment.approved());
      status.setText(quote==null?"Paso 03 pendiente: calcula y aplica primero la tarifa del envío.":"Tarifa aplicada. Continúa con el registro del cobro.");
    };
    shipmentsBox.addActionListener(e->updateSelection.run());
    Runnable load=()->runAsync(()->{List<Map<String,Object>> data=asList(request("GET","/envios",null));for(var item:data)restoreQuote(item);shipmentRows.clear();shipmentRows.addAll(data);SwingUtilities.invokeLater(()->{shipmentsBox.removeAllItems();for(var item:shipmentRows)shipmentsBox.addItem(shipmentLabel(item));if(!pendingCobroShipmentId.isBlank())for(int i=0;i<shipmentRows.size();i++)if(idOf(shipmentRows.get(i)).equals(pendingCobroShipmentId)){shipmentsBox.setSelectedIndex(i);pendingCobroShipmentId="";break;}status.setText("Envíos cargados: "+shipmentRows.size()+".");updateSelection.run();});},error->status.setText("No se pudieron cargar los envíos: "+error));
    register.addActionListener(e->{String id=shipmentId.getText().trim(),amountText=amount.getText().trim(),currencyValue=currency.getText().trim(),paymentMethod=String.valueOf(method.getSelectedItem()),referenceValue=reference.getText().trim();if(!isCanonicalUuid(id)){showError(status,"HTTP 400: id_envio debe ser un UUID válido.");return;}if(loadQuote(id)==null){showError(status,"Primero calcula y aplica la tarifa del envío.");return;}double paymentAmount;try{paymentAmount=parseWeight(amountText);if(!Double.isFinite(paymentAmount)||paymentAmount<=0)throw new NumberFormatException();}catch(NumberFormatException ex){showError(status,"HTTP 400: monto debe ser numérico y mayor que 0.");return;}if(!currencyValue.matches("[A-Za-z]{3}")){showError(status,"HTTP 400: moneda debe ser un código de 3 letras.");return;}if(!Set.of("efectivo","tarjeta","transferencia").contains(paymentMethod)){showError(status,"HTTP 400: medio_pago debe ser efectivo, tarjeta o transferencia.");return;}if(referenceValue.length()>100){showError(status,"HTTP 400: referencia_operacion no puede superar 100 caracteres.");return;}if(!paymentMethod.equals("efectivo")&&referenceValue.isBlank()){showError(status,"HTTP 400: referencia_operacion es obligatoria para pagos digitales.");return;}String normalizedCurrency=currencyValue.toUpperCase(Locale.ROOT);Map<String,Object> payload=map("id_envio",id,"monto",paymentAmount,"moneda",normalizedCurrency,"medio_pago",paymentMethod,"referencia_operacion",referenceValue.isBlank()?null:referenceValue);register.setEnabled(false);status.setText("Registrando cobro en POST /cobros; esperando confirmación del servicio…");runAsync(()->{Map<String,Object> response=asMap(request("POST","/cobros",payload));PaymentData payment=new PaymentData(requiredValue(response,"id_cobro"),requiredValue(response,"estado_pago"),paymentMethod,paymentAmount,normalizedCurrency,requiredValue(response,"fecha_hora"));savePayment(id,payment);SwingUtilities.invokeLater(()->{cobroId.setText(payment.id());resultId.setText("id_cobro: "+payment.id());resultState.setText("estado_pago: "+payment.status());resultState.setForeground(payment.approved()?new Color(30,110,80):Color.RED);resultDate.setText("fecha_hora: "+payment.date());if(payment.approved())status.setText("Cobro aprobado. Continúa a Guía desde este paso.");else showError(status,"HTTP 422: Pago rechazado por la pasarela o el banco; no se habilita la emisión de la guía.");for(Runnable refresh:RECEIPT_REFRESHERS)refresh.run();register.setEnabled(!payment.approved());continueGuide.setEnabled(payment.approved());});},error->{status.setText(friendlyPaymentError(error));register.setEnabled(true);});});
    consult.addActionListener(e->{String shipment=idOfSelectedShipment(shipmentsBox,shipmentRows),id=cobroId.getText().trim();if(shipment.isBlank()){showError(status,"Selecciona el envío asociado al cobro.");return;}if(id.isBlank()){showError(status,"Ingresa el id_cobro que deseas consultar.");return;}if(!isCanonicalUuid(id)){showError(status,"HTTP 400: id_cobro debe ser un UUID válido.");return;}String selectedMethod=String.valueOf(method.getSelectedItem()),currencyValue=currency.getText().trim();consult.setEnabled(false);status.setText("Consultando GET /cobros/"+id+"…");String selectedShipmentId=shipment;runAsync(()->{Map<String,Object> response=asMap(request("GET","/cobros/"+enc(id),null));PaymentData previous=loadPayment(selectedShipmentId);boolean same=previous!=null&&previous.id().equals(id);PaymentData payment=new PaymentData(requiredValue(response,"id_cobro"),requiredValue(response,"estado_pago"),same?previous.method():selectedMethod,same?previous.amount():0d,same?previous.currency():currencyValue,requiredValue(response,"fecha_hora"));savePayment(selectedShipmentId,payment);SwingUtilities.invokeLater(()->{cobroId.setText(payment.id());resultId.setText("id_cobro: "+payment.id());resultState.setText("estado_pago: "+payment.status());resultState.setForeground(payment.approved()?new Color(30,110,80):Color.RED);resultDate.setText("fecha_hora: "+payment.date());status.setText("Estado consultado: "+payment.status()+".");for(Runnable refresh:RECEIPT_REFRESHERS)refresh.run();register.setEnabled(!payment.approved());continueGuide.setEnabled(payment.approved());consult.setEnabled(true);});},error->{status.setText(friendlyPaymentError(error));consult.setEnabled(true);});});
    continueGuide.addActionListener(e->{String id=idOfSelectedShipment(shipmentsBox,shipmentRows);PaymentData payment=loadPayment(id);if(id.isBlank()||payment==null||!payment.approved()){showError(status,"HTTP 422: La guía solo se puede emitir después de aprobar el cobro.");return;}selectedGuideId=id;selectedGuideCobroId=payment.id();refreshGuide.run();tabs.setSelectedComponent(guideTab);});
    refreshCobros=load;reload.addActionListener(e->load.run());JScrollPane scroll=new JScrollPane(content);scroll.setBorder(null);scroll.getVerticalScrollBar().setUnitIncrement(16);p.add(scroll,BorderLayout.CENTER);p.add(status,BorderLayout.SOUTH);load.run();return p;
  }
  private static String idOfSelectedShipment(JComboBox<String> choices,List<Map<String,Object>> shipments){Object selected=choices.getSelectedItem();if(selected==null)return "";for(var item:shipments)if(shipmentLabel(item).equals(String.valueOf(selected)))return idOf(item);return "";}

  private JPanel receiptPanel(){
    JPanel p=page("Boleta de servicio","Comprobante de la tarifa aplicada al envío.");
    JPanel content=new JPanel();content.setOpaque(false);content.setLayout(new BoxLayout(content,BoxLayout.Y_AXIS));
    JPanel selector=new JPanel(new BorderLayout(8,6));selector.setBackground(Color.WHITE);selector.setBorder(BorderFactory.createTitledBorder("Seleccionar envío cotizado"));JComboBox<String> choices=new JComboBox<>();JButton reload=new JButton("Actualizar lista (GET)");selector.add(choices,BorderLayout.CENTER);selector.add(reload,BorderLayout.EAST);content.add(selector);content.add(Box.createVerticalStrut(12));
    JPanel invoice=new JPanel(new BorderLayout(10,15));invoice.setBackground(Color.WHITE);invoice.setBorder(new EmptyBorder(18,18,18,18));
    JPanel invoiceHeading=new JPanel(new BorderLayout());invoiceHeading.setOpaque(false);JPanel title=new JPanel(new GridLayout(0,1,3,3));title.setOpaque(false);JLabel caption=new JLabel("COMPROBANTE DE TARIFA");caption.setForeground(new Color(87,100,112));JLabel number=new JLabel("Boleta N° —");number.setFont(number.getFont().deriveFont(Font.BOLD,16f));title.add(caption);title.add(number);JButton continuePayment=new JButton("Continuar a Cobro");continuePayment.setEnabled(false);continuePayment.setToolTipText("Registra o confirma el cobro en el paso 05.");invoiceHeading.add(title,BorderLayout.WEST);invoiceHeading.add(continuePayment,BorderLayout.EAST);invoice.add(invoiceHeading,BorderLayout.NORTH);
    JPanel details=new JPanel(new GridLayout(1,4,18,8));details.setOpaque(false);JLabel customer=new JLabel("Cliente: —"),date=new JLabel("Fecha: —"),route=new JLabel("Ruta: —"),service=new JLabel("Servicio: —");for(JLabel label:List.of(customer,date,route,service)){label.setVerticalAlignment(SwingConstants.TOP);label.setPreferredSize(new Dimension(180,90));details.add(label);}invoice.add(details,BorderLayout.CENTER);
    JPanel totals=new JPanel(new GridLayout(0,1,6,6));totals.setBackground(new Color(248,250,252));totals.setBorder(new EmptyBorder(16,12,16,12));JLabel subtotal=new JLabel("Tarifa base: —"),surcharges=new JLabel("Recargos: —"),vat=new JLabel("IGV: —"),total=new JLabel("Tarifa total: —");for(JLabel label:List.of(subtotal,surcharges,vat,total)){label.setFont(label.getFont().deriveFont(15f));totals.add(label);}invoice.add(totals,BorderLayout.SOUTH);content.add(invoice);
    JLabel paymentStatus=new JLabel("Pago: pendiente");content.add(Box.createVerticalStrut(8));content.add(paymentStatus);
    JLabel status=new JLabel("Selecciona un envío con tarifa calculada.");
    List<Map<String,Object>> shipments=new ArrayList<>(),clients=new ArrayList<>();
    Runnable showSelected=()->{Object selected=choices.getSelectedItem();if(selected==null){number.setText("Boleta N° —");customer.setText("Cliente: —");date.setText("Fecha: —");route.setText("Ruta: —");service.setText("Servicio: —");subtotal.setText("Tarifa base: —");surcharges.setText("Recargos: —");vat.setText("IGV: —");total.setText("Tarifa total: —");paymentStatus.setText("Pago: pendiente");paymentStatus.setForeground(Color.BLACK);status.setText("No hay envíos cargados.");continuePayment.setEnabled(false);return;}Map<String,Object> shipment=null;for(var item:shipments)if(shipmentLabel(item).equals(String.valueOf(selected))){shipment=item;break;}if(shipment==null)return;String id=idOf(shipment),shortCode=id.length()>8?id.substring(0,8).toUpperCase(Locale.ROOT):id.toUpperCase(Locale.ROOT);number.setText("Boleta N° BOL-"+shortCode);String senderName=clientDescription(clients,val(shipment,"id_remitente")),recipientName=clientDescription(clients,val(shipment,"id_destinatario"));customer.setText("<html><b>Cliente:</b> "+html(senderName)+" → "+html(recipientName)+"</html>");route.setText("<html><b>Ruta:</b> "+html(val(shipment,"origen"))+" → "+html(val(shipment,"destino"))+"</html>");QuoteData quote=loadQuote(id);PaymentData payment=loadPayment(id);boolean paid=payment!=null&&payment.approved();continuePayment.setEnabled(quote!=null);if(payment==null){paymentStatus.setText("Pago: pendiente");paymentStatus.setForeground(Color.BLACK);}else{paymentStatus.setText("Pago: "+html(payment.status())+" · Cobro "+html(payment.id())+(payment.date()==null?"":" · "+html(payment.date())));paymentStatus.setForeground(paid?new Color(30,110,80):Color.RED);}if(quote==null){date.setText("<html><b>Fecha:</b> —</html>");service.setText("<html><b>Servicio:</b> "+html(val(shipment,"linea_negocio"))+" ("+html(val(shipment,"peso_kg"))+" kg)</html>");subtotal.setText("Tarifa base: Pendiente de cálculo");surcharges.setText("Recargos: Pendiente");vat.setText("IGV: Pendiente");total.setText("Tarifa total: Pendiente");status.setText("Calcula y aplica la tarifa; después, registra el pago en la pestaña Cobro.");}else{date.setText("<html><b>Fecha:</b> "+html(quote.appliedDate())+"</html>");service.setText("<html><b>Servicio:</b> "+html(quote.service())+" · "+html(quote.businessLine())+" · "+String.format(Locale.US,"%.2f",quote.weight())+" kg</html>");subtotal.setText("Tarifa base: "+money(quote.base(),quote.currency()));surcharges.setText("Recargos: "+money(quote.surcharges(),quote.currency()));vat.setText("IGV: "+money(quote.vat(),quote.currency()));total.setText("Tarifa total: "+money(quote.total(),quote.currency()));status.setText(paid?"Pago aprobado. Confirma el cobro en el paso 05 para continuar a Guía.":"Registra el pago desde el paso 05 (Cobro) para emitir la guía.");}};
    choices.addActionListener(e->showSelected.run());
    continuePayment.addActionListener(e->{Object selected=choices.getSelectedItem();if(selected==null){showError(status,"Selecciona un envío antes de continuar al cobro.");return;}for(var item:shipments)if(shipmentLabel(item).equals(String.valueOf(selected))){String id=idOf(item);if(loadQuote(id)==null){showError(status,"Calcula y aplica primero la tarifa del envío.");return;}pendingCobroShipmentId=id;if(tabs.getSelectedComponent()==cobroTab)refreshCobros.run();else tabs.setSelectedComponent(cobroTab);break;}});
    RECEIPT_REFRESHERS.add(showSelected);
    Runnable load=()->runAsync(()->{var shipmentData=asList(request("GET","/envios",null));var clientData=asList(request("GET","/clientes",null));shipments.clear();shipments.addAll(shipmentData);for(var item:shipments){restoreQuote(item);loadPayment(idOf(item));}clients.clear();clients.addAll(clientData);SwingUtilities.invokeLater(()->{choices.removeAllItems();for(var item:shipments)choices.addItem(shipmentLabel(item));showSelected.run();});},error->status.setText("No se pudieron cargar datos para la boleta: "+error));
    refreshReceipt=load;reload.addActionListener(e->load.run());JScrollPane scroll=new JScrollPane(content);scroll.setBorder(null);scroll.getVerticalScrollBar().setUnitIncrement(16);p.add(scroll,BorderLayout.CENTER);p.add(status,BorderLayout.SOUTH);load.run();return p;
  }
  private JPanel guidePanel(){
    JPanel p=page("Guía de seguimiento","Emisión de guía para envíos pagados y consulta del enlace de rastreo.");
    JPanel content=new JPanel();content.setOpaque(false);content.setLayout(new BoxLayout(content,BoxLayout.Y_AXIS));
    JPanel head=new JPanel(new BorderLayout(8,8));head.setOpaque(false);JPanel titles=new JPanel(new GridLayout(0,1,3,3));titles.setOpaque(false);JLabel continuation=new JLabel("CONTINUIDAD DE BOLETA N° —");continuation.setForeground(new Color(87,100,112));JLabel guideNumber=new JLabel("Guía de seguimiento · Pendiente");guideNumber.setFont(guideNumber.getFont().deriveFont(Font.BOLD,17f));titles.add(continuation);titles.add(guideNumber);JPanel buttons=new JPanel(new FlowLayout(FlowLayout.RIGHT));buttons.setOpaque(false);JButton reload=new JButton("Actualizar envíos (GET)"),back=new JButton("Volver a Boleta"),generate=new JButton("1. Generar guía"),consult=new JButton("2. Consultar guía"),open=new JButton("3. Abrir seguimiento"),continueLogistics=new JButton("Continuar a Logística");generate.setEnabled(false);consult.setEnabled(false);open.setEnabled(false);continueLogistics.setEnabled(false);buttons.add(reload);buttons.add(back);buttons.add(generate);buttons.add(consult);buttons.add(open);head.add(titles,BorderLayout.WEST);head.add(buttons,BorderLayout.EAST);content.add(head);content.add(Box.createVerticalStrut(12));
    JPanel summary=new JPanel(new GridLayout(0,1,8,8));summary.setBackground(Color.WHITE);summary.setBorder(new EmptyBorder(16,14,16,14));JLabel shipmentLabel=new JLabel("Envío: —"),route=new JLabel("Ruta: —"),paymentLabel=new JLabel("Cobro: —"),state=new JLabel("GUÍA NO EMITIDA"),codeLabel=new JLabel("Código de guía: —"),urlLabel=new JLabel("URL de seguimiento: —"),dateLabel=new JLabel("Fecha de emisión: —");state.setForeground(new Color(87,100,112));for(JLabel label:List.of(shipmentLabel,route,paymentLabel,state,codeLabel,urlLabel,dateLabel))summary.add(label);content.add(summary);content.add(Box.createVerticalStrut(8));
    JLabel note=new JLabel("La guía se emite en el backend solo después de que Cobros confirma el pago aprobado.");note.setForeground(new Color(87,100,112));content.add(note);JLabel msg=new JLabel("Selecciona una boleta con pago aprobado.");content.add(Box.createVerticalStrut(6));content.add(msg);JPanel nextStep=new JPanel(new FlowLayout(FlowLayout.RIGHT));nextStep.setOpaque(false);nextStep.add(continueLogistics);content.add(nextStep);
    List<Map<String,Object>> shipments=new ArrayList<>();Set<String> consultedGuides=new HashSet<>();
    Runnable render=()->{
      if(selectedGuideId.isBlank()){
        continuation.setText("CONTINUIDAD DE BOLETA N° —");guideNumber.setText("Guía de seguimiento · Pendiente");
        shipmentLabel.setText("Envío: —");route.setText("Ruta: —");paymentLabel.setText("Cobro: —");
        state.setText("GUÍA NO EMITIDA");codeLabel.setText("Código de guía: —");
        urlLabel.setText("URL de seguimiento: —");dateLabel.setText("Fecha de emisión: —");
        generate.setEnabled(false);consult.setEnabled(false);open.setEnabled(false);continueLogistics.setEnabled(false);
        return;
      }
      Map<String,Object> shipment=null;
      for(var item:shipments)if(idOf(item).equals(selectedGuideId)){shipment=item;break;}
      String shortCode=selectedGuideId.length()>8?selectedGuideId.substring(0,8).toUpperCase(Locale.ROOT):selectedGuideId.toUpperCase(Locale.ROOT);
      PaymentData payment=loadPayment(selectedGuideId);
      if(payment!=null)selectedGuideCobroId=payment.id();
      GuideData guide=loadGuide(selectedGuideId);QuoteData quote=loadQuote(selectedGuideId);
      boolean guideConsulted=consultedGuides.contains(selectedGuideId);
      continuation.setText("CONTINUIDAD DE BOLETA N° BOL-"+shortCode);
      guideNumber.setText(guide==null?"Guía de seguimiento · Pendiente":"Guía de seguimiento · "+guide.code());
      shipmentLabel.setText("Envío: "+selectedGuideId);
      String origin=shipment==null?(quote==null?"—":quote.origin()):val(shipment,"origen");
      String destination=shipment==null?(quote==null?"—":quote.destination()):val(shipment,"destino");
      route.setText("Ruta: "+origin+" → "+destination+(quote==null?"":" · Total boleta: "+money(quote.total(),quote.currency())));
      paymentLabel.setText(payment==null?"Cobro: pendiente":"Cobro: "+payment.id()+" · "+payment.status());
      paymentLabel.setForeground(payment!=null&&payment.approved()?new Color(30,110,80):Color.RED);
      state.setText(guide==null?"GUÍA NO EMITIDA":"GUÍA EMITIDA");
      state.setForeground(guide==null?new Color(150,100,20):new Color(30,110,80));
      codeLabel.setText("Código de guía: "+(guide==null?"Pendiente":guide.code()));
      urlLabel.setText("URL de seguimiento: "+(guide==null?"Pendiente":guide.trackingUrl()));
      dateLabel.setText("Fecha de emisión: "+(guide==null?"Pendiente":guide.issuedAt()));
      generate.setEnabled(payment!=null&&payment.approved()&&guide==null);
      consult.setEnabled(guide!=null);
      open.setEnabled(guide!=null&&guide.trackingUrl()!=null&&!guide.trackingUrl().isBlank()&&guideConsulted);
      continueLogistics.setEnabled(guide!=null&&guideConsulted);
      if(payment==null||!payment.approved())msg.setText("Registra un pago aprobado desde la pestaña Cobro para poder generar la guía.");
      else if(guide==null)msg.setText("Paso 1: genera la guía para obtener el código de seguimiento.");
      else if(!guideConsulted)msg.setText("Paso 2: consulta la guía para verificar sus datos y continuar a Logística.");
      else msg.setText("Guía consultada. Puedes abrir el seguimiento o continuar a Logística.");
    };
    refreshGuide=render;
    generate.addActionListener(e->{if(selectedGuideId.isBlank()){showError(msg,"Selecciona una boleta con pago aprobado antes de generar la guía.");return;}PaymentData payment=loadPayment(selectedGuideId);if(payment==null||!payment.approved()){showError(msg,"HTTP 422: El pago no está aprobado; no se puede emitir la guía.");return;}String shipmentId=selectedGuideId,cobroId=payment.id();selectedGuideCobroId=cobroId;generate.setEnabled(false);msg.setText("Solicitando POST /guias…");runAsync(()->{Map<String,Object> response=asMap(request("POST","/guias",map("id_envio",shipmentId,"id_cobro",cobroId)));GuideData guide=new GuideData(requiredValue(response,"codigo_guia"),requiredValue(response,"url_seguimiento"),requiredValue(response,"fecha_emision"),cobroId);saveGuide(shipmentId,guide);SwingUtilities.invokeLater(()->{render.run();msg.setText("Guía emitida y guardada en el backend.");});},error->{msg.setText(friendlyGuideError(error));generate.setEnabled(true);});});
    consult.addActionListener(e->{GuideData guide=loadGuide(selectedGuideId);if(guide==null){showError(msg,"No hay código de guía emitido para consultar.");return;}String shipmentId=selectedGuideId,code=guide.code();consult.setEnabled(false);open.setEnabled(false);msg.setText("Consultando GET /guias/"+code+"…");runAsync(()->{Map<String,Object> response=asMap(request("GET","/guias/"+enc(code),null));GuideData updated=new GuideData(requiredValue(response,"codigo_guia"),requiredValue(response,"url_seguimiento"),requiredValue(response,"fecha_emision"),guide.paymentId());saveGuide(shipmentId,updated);SwingUtilities.invokeLater(()->{consultedGuides.add(shipmentId);render.run();msg.setText("Datos de guía actualizados. Puedes abrir el seguimiento o continuar a Logística.");});},error->{msg.setText(friendlyGuideError(error));consult.setEnabled(true);});});
    open.addActionListener(e->{GuideData guide=loadGuide(selectedGuideId);if(guide==null||guide.trackingUrl()==null){showError(msg,"No hay URL de seguimiento disponible; consulta primero la guía.");return;}try{if(!Desktop.isDesktopSupported())throw new IllegalStateException("Este equipo no permite abrir enlaces automáticamente.");Desktop.getDesktop().browse(URI.create(guide.trackingUrl()));}catch(Exception ex){showError(msg,"No se pudo abrir el enlace de seguimiento: "+ex.getMessage());}});
    continueLogistics.addActionListener(e->{GuideData guide=loadGuide(selectedGuideId);if(guide==null||!consultedGuides.contains(selectedGuideId)){showError(msg,"Consulta la guía emitida antes de continuar a Logística.");return;}if(logisticsGuideCodeField==null){showError(msg,"No se pudo preparar el código de guía para Logística.");return;}logisticsGuideCodeField.setText(guide.code());tabs.setSelectedComponent(logisticsTab);});
    back.addActionListener(e->{if(receiptTab!=null)tabs.setSelectedComponent(receiptTab);});
    reload.addActionListener(e->runAsync(()->{var data=asList(request("GET","/envios",null));shipments.clear();shipments.addAll(data);SwingUtilities.invokeLater(render);},error->msg.setText("No se pudieron actualizar los envíos: "+error)));
    reload.doClick();JScrollPane scroll=new JScrollPane(content);scroll.setBorder(null);scroll.getVerticalScrollBar().setUnitIncrement(16);p.add(scroll,BorderLayout.CENTER);p.add(msg,BorderLayout.SOUTH);return p;
  }
  private static String clientDescription(List<Map<String,Object>> clients,String id){for(var client:clients)if(idOf(client).equals(id)){String document=val(client,"tipo_documento")+" "+val(client,"numero_documento");return val(client,"nombres")+" ("+document+")";}return id.isBlank()?"No asignado":id;}
  private static String html(String value){return value.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;");}
  private record QuoteData(double base,double surcharges,double vat,double total,String currency,String businessLine,String service,double weight,String origin,String destination,String appliedDate){}
  private record PaymentData(String id,String status,String method,double amount,String currency,String date){boolean approved(){return "aprobado".equalsIgnoreCase(status);}}
  private record GuideData(String code,String trackingUrl,String issuedAt,String paymentId){}

  private static void saveQuote(String shipmentId,QuoteData quote){try{String serialized=JSON.writeValueAsString(quote);SETTINGS.put("quote."+shipmentId,serialized);SETTINGS.flush();QUOTES.put(shipmentId,quote);}catch(Exception ex){throw new IllegalStateException("No se pudo guardar la boleta localmente: "+ex.getMessage(),ex);}}
  private static QuoteData loadQuote(String shipmentId){QuoteData cached=QUOTES.get(shipmentId);if(cached!=null)return cached;String serialized=SETTINGS.get("quote."+shipmentId,null);if(serialized==null||serialized.isBlank())return null;try{QuoteData quote=JSON.readValue(serialized,QuoteData.class);if(quote.currency()==null||quote.businessLine()==null||quote.service()==null||quote.appliedDate()==null)throw new IllegalArgumentException("Formato de boleta anterior");QUOTES.put(shipmentId,quote);return quote;}catch(Exception ex){SETTINGS.remove("quote."+shipmentId);return null;}}
  private static void restoreQuote(Map<String,Object> shipment){String id=idOf(shipment);if(id.isBlank())return;Object base=shipment.get("tarifa_base"),surcharges=shipment.get("recargos"),vat=shipment.get("igv"),total=shipment.get("tarifa_total");String currency=val(shipment,"moneda"),service=val(shipment,"servicio");if(!(base instanceof Number b)||!(surcharges instanceof Number s)||!(vat instanceof Number i)||!(total instanceof Number t)||currency.isBlank()||service.isBlank())return;String applied=val(shipment,"fecha_cotizacion");if(applied.isBlank())applied=java.time.LocalDate.now().toString();saveQuote(id,new QuoteData(b.doubleValue(),s.doubleValue(),i.doubleValue(),t.doubleValue(),currency,val(shipment,"linea_negocio"),service,parseWeight(val(shipment,"peso_kg")),val(shipment,"origen"),val(shipment,"destino"),applied));}
  private static void savePayment(String shipmentId,PaymentData payment){try{SETTINGS.put("payment."+shipmentId,JSON.writeValueAsString(payment));SETTINGS.flush();PAYMENTS.put(shipmentId,payment);}catch(Exception ex){throw new IllegalStateException("El pago se aprobó, pero no se pudo guardar su referencia local: "+ex.getMessage(),ex);}}
  private static PaymentData loadPayment(String shipmentId){PaymentData cached=PAYMENTS.get(shipmentId);if(cached!=null)return cached;String serialized=SETTINGS.get("payment."+shipmentId,null);if(serialized==null||serialized.isBlank())return null;try{PaymentData payment=JSON.readValue(serialized,PaymentData.class);if(payment.id()==null||payment.status()==null)throw new IllegalArgumentException("Pago local incompleto");PAYMENTS.put(shipmentId,payment);return payment;}catch(Exception ex){SETTINGS.remove("payment."+shipmentId);return null;}}
  private static void saveGuide(String shipmentId,GuideData guide){try{SETTINGS.put("guide."+shipmentId,JSON.writeValueAsString(guide));SETTINGS.flush();GUIDES.put(shipmentId,guide);}catch(Exception ex){throw new IllegalStateException("La guía se generó, pero no se pudo guardar localmente: "+ex.getMessage(),ex);}}
  private static GuideData loadGuide(String shipmentId){GuideData cached=GUIDES.get(shipmentId);if(cached!=null)return cached;String serialized=SETTINGS.get("guide."+shipmentId,null);if(serialized==null||serialized.isBlank())return null;try{GuideData guide=JSON.readValue(serialized,GuideData.class);if(guide.code()==null||guide.paymentId()==null)throw new IllegalArgumentException("Guía local incompleta");GUIDES.put(shipmentId,guide);return guide;}catch(Exception ex){SETTINGS.remove("guide."+shipmentId);return null;}}

  @SuppressWarnings("unchecked") private static Map<String,Object> asMap(Object value){if(value instanceof Map<?,?> map)return (Map<String,Object>)map;throw new IllegalArgumentException("El servicio devolvió una respuesta sin el desglose esperado.");}
  private static double numberValue(Map<String,Object> values,String key){Object value=values.get(key);if(value instanceof Number number)return number.doubleValue();if(value instanceof String text)try{return Double.parseDouble(text);}catch(NumberFormatException ignored){}throw new IllegalArgumentException("La respuesta del servicio no incluye un valor numérico válido para "+key+".");}
  private static String requiredValue(Map<String,Object> values,String key){String value=val(values,key).trim();if(value.isEmpty())throw new IllegalArgumentException("La respuesta del servicio no incluye "+key+".");return value;}
  private static String money(double value,String currency){return currency+" "+String.format(Locale.US,"%.2f",value);}
  private static String friendlyTariffError(String error){if(error.contains("HTTP 400"))return "400 · Datos inválidos (peso no positivo o campo faltante).";if(error.contains("HTTP 401"))return "401 · No autenticado";if(error.contains("HTTP 404"))return "404 · Sin tarifa definida para esa línea, origen y destino";if(error.contains("HTTP 503"))return "503 · Servicio no disponible";return error;}
  private static String friendlyPaymentError(String error){if(error.contains("HTTP 400"))return "400 · Datos inválidos (monto no positivo o campo faltante).";if(error.contains("HTTP 401"))return "401 · No autenticado";if(error.contains("HTTP 404"))return "404 · Cobro no encontrado (en consultas).";if(error.contains("HTTP 409"))return "409 · Cobro duplicado (mismo envío y referencia de operación).";if(error.contains("HTTP 422"))return "422 · Pago rechazado por la pasarela o el banco.";if(error.contains("HTTP 503"))return "503 · Servicio no disponible";return error;}
  private static String friendlyGuideError(String error){if(error.contains("HTTP 400"))return "400 · Datos inválidos (UUID de envío o cobro).";if(error.contains("HTTP 401"))return "401 · No autenticado";if(error.contains("HTTP 404"))return error.contains("Guía no encontrada")?"404 · Guía no encontrada":"404 · Envío o cobro no encontrado";if(error.contains("HTTP 409"))return "409 · Ya existe una guía para este envío.";if(error.contains("HTTP 422"))return "422 · El pago no está aprobado o no corresponde al envío.";if(error.contains("HTTP 503"))return "503 · Servicio no disponible (incluye Envíos o Cobros).";return error;}

  private JTextField logisticsRouteLotField;
  private JComboBox<String> logisticsRouteZoneField;
  private JButton logisticsRouteAssignButton;
  private JTextField logisticsDeliveryRouteField;
  private JTextField logisticsDeliveryCodeField;
  private JButton logisticsDeliverySubmitButton;

  private JPanel logisticsPanel() {
    JPanel panel=page("Logística de envíos","Clasificación CCPL, asignación de rutas, entregas de última milla y trazabilidad.");
    JTabbedPane services=new JTabbedPane();
    services.addTab("Clasificación",classificationLogisticsPanel());
    services.addTab("Ruta",routeLogisticsPanel());
    services.addTab("Distribución",deliveryLogisticsPanel());
    services.addTab("Trazabilidad",trackingLogisticsPanel());
    panel.add(services,BorderLayout.CENTER);
    return panel;
  }

  private JPanel classificationLogisticsPanel() {
    JPanel panel=page("Clasificación CCPL","Ordena un envío por destino y lo incorpora a un lote. La operación se procesa en segundo plano.");
    JPanel content=new JPanel(new BorderLayout(8,8));content.setOpaque(false);
    JPanel form=formGrid();
    JTextField guide=field(form,"Código de guía emitida (paso 06)",""),weight=field(form,"Peso (kg)","1.0"),ubigeo=field(form,"Ubigeo destino (6 dígitos)","");
    logisticsGuideCodeField=guide;
    JComboBox<String> ccpl=combo(form,"Centro de clasificación","CCPL-LIM","CCPL-CUS","CCPL-ARE","CCPL-CHI");
    JComboBox<String> type=combo(form,"Tipo de envío","Encomienda","Personal","Empresarial","Filatelia");
    JTextField requestId=new JTextField(32);JButton submit=new JButton("Clasificar envío (POST)"),poll=new JButton("Consultar solicitud (GET)");
    requestId.setEditable(false);
    poll.setEnabled(false);
    JPanel controls=new JPanel(new FlowLayout(FlowLayout.LEFT));controls.setOpaque(false);
    controls.add(submit);controls.add(new JLabel("id_solicitud:"));controls.add(requestId);controls.add(poll);
    JTextArea output=logisticsOutput();JLabel status=new JLabel("POST /clasificaciones devuelve 202 e id_solicitud.");
    JPanel requestPanel=new JPanel(new BorderLayout(6,6));requestPanel.setOpaque(false);
    requestPanel.add(form,BorderLayout.NORTH);requestPanel.add(controls,BorderLayout.CENTER);
    content.add(requestPanel,BorderLayout.NORTH);content.add(new JScrollPane(output),BorderLayout.CENTER);content.add(status,BorderLayout.SOUTH);
    submit.addActionListener(e->{
      String code=guide.getText().trim(),destinationCode=ubigeo.getText().trim();double kilograms;
      try{kilograms=parseWeight(weight.getText());if(!Double.isFinite(kilograms)||kilograms<=0)throw new NumberFormatException();}
      catch(NumberFormatException ex){showError(status,"HTTP 400: peso_kg debe ser numérico y mayor que 0.");return;}
      if(code.isBlank()||code.length()>18){showError(status,"HTTP 400: codigo_guia es obligatorio (máximo 18 caracteres).");return;}
      if(!destinationCode.matches("\\d{6}")){showError(status,"HTTP 400: ubigeo_destino debe tener 6 dígitos.");return;}
      Map<String,Object> payload=map("codigo_guia",code,"id_ccpl",ccpl.getSelectedItem(),"peso_kg",kilograms,
          "ubigeo_destino",destinationCode,"tipo_envio",type.getSelectedItem());
      if(logisticsRouteLotField!=null)logisticsRouteLotField.setText("");
      if(logisticsRouteAssignButton!=null)logisticsRouteAssignButton.setEnabled(false);
      submit.setEnabled(false);
      callLogistics("POST","/clasificaciones",payload,output,status,response->{
        Map<String,Object> accepted=asMap(response);requestId.setText(val(accepted,"id_solicitud"));
        poll.setEnabled(!requestId.getText().isBlank());submit.setEnabled(true);
      },error->submit.setEnabled(true));
    });
    poll.addActionListener(e->pollLogisticsOperation(requestId,output,status,result->{
      String lotId=val(result,"id_lote");
      if(!isCanonicalUuid(lotId)){showError(status,"La clasificación no devolvió un id_lote UUID válido.");return;}
      if(logisticsRouteLotField!=null)logisticsRouteLotField.setText(lotId);
      if(logisticsRouteZoneField!=null)logisticsRouteZoneField.setSelectedItem(val(result,"zona_destino"));
      if(logisticsRouteAssignButton!=null)logisticsRouteAssignButton.setEnabled(true);
    }));
    panel.add(content,BorderLayout.CENTER);return panel;
  }

  private JPanel routeLogisticsPanel() {
    JPanel panel=page("Asignación de ruta","Asigna transporte y vehículo disponible para un lote clasificado.");
    JPanel content=new JPanel(new BorderLayout(8,8));content.setOpaque(false);
    JPanel form=formGrid();
    logisticsRouteLotField=field(form,"ID de lote (UUID)","");
    logisticsRouteLotField.setEditable(false);
    logisticsRouteZoneField=combo(form,"Zona de destino","Lima Centro","Lima Norte","Cusco Centro","Arequipa Centro","Chiclayo Centro");
    JTextField date=field(form,"Fecha de reparto (AAAA-MM-DD)",LocalDate.now().plusDays(1).toString());
    JTextField requestId=new JTextField(32),routeId=new JTextField(32);
    JButton assign=new JButton("Asignar ruta (POST)"),poll=new JButton("Consultar solicitud (GET)"),consult=new JButton("Consultar ruta (GET)");
    logisticsRouteAssignButton=assign;assign.setEnabled(isCanonicalUuid(logisticsRouteLotField.getText()));
    requestId.setEditable(false);routeId.setEditable(false);
    poll.setEnabled(false);consult.setEnabled(false);
    JPanel controls=new JPanel(new FlowLayout(FlowLayout.LEFT));controls.setOpaque(false);
    controls.add(assign);controls.add(new JLabel("id_solicitud:"));controls.add(requestId);controls.add(poll);
    JPanel lookup=new JPanel(new FlowLayout(FlowLayout.LEFT));lookup.setOpaque(false);
    lookup.add(new JLabel("id_ruta:"));lookup.add(routeId);lookup.add(consult);
    JPanel requestPanel=new JPanel(new BorderLayout(6,6));requestPanel.setOpaque(false);
    requestPanel.add(form,BorderLayout.NORTH);requestPanel.add(controls,BorderLayout.CENTER);requestPanel.add(lookup,BorderLayout.SOUTH);
    JTextArea output=logisticsOutput();JLabel status=new JLabel("POST /rutas responde 202; consulta la solicitud para recuperar id_ruta.");
    content.add(requestPanel,BorderLayout.NORTH);content.add(new JScrollPane(output),BorderLayout.CENTER);content.add(status,BorderLayout.SOUTH);
    assign.addActionListener(e->{
      String lot=logisticsRouteLotField.getText().trim();LocalDate deliveryDate;
      if(!isCanonicalUuid(lot)){showError(status,"HTTP 400: id_lote debe ser un UUID válido.");return;}
      try{deliveryDate=LocalDate.parse(date.getText().trim());}
        catch(Exception ex){showError(status,"HTTP 400: fecha_reparto debe ser una fecha ISO 8601 válida (AAAA-MM-DD).");return;}
      Map<String,Object> payload=map("id_lote",lot,"zona_destino",logisticsRouteZoneField.getSelectedItem(),
          "fecha_reparto",deliveryDate.toString());
      assign.setEnabled(false);consult.setEnabled(false);
      callLogistics("POST","/rutas",payload,output,status,response->{
        requestId.setText(val(asMap(response),"id_solicitud"));poll.setEnabled(!requestId.getText().isBlank());assign.setEnabled(false);
      },error->assign.setEnabled(true));
    });
    poll.addActionListener(e->pollLogisticsOperation(requestId,output,status,result->{
      String id=val(result,"id_ruta");
      if(!isCanonicalUuid(id)){showError(status,"La asignación no devolvió un id_ruta UUID válido.");return;}
      routeId.setText(id);consult.setEnabled(true);
    }));
    consult.addActionListener(e->{
      String id=routeId.getText().trim();if(!isCanonicalUuid(id)){showError(status,"HTTP 400: id_ruta debe ser un UUID válido.");return;}
      callLogistics("GET","/rutas/"+enc(id),null,output,status,response->{
        Map<String,Object> route=asMap(response);
        String resolvedRoute=val(route,"id_ruta");
        if(!isCanonicalUuid(resolvedRoute)){showError(status,"La respuesta de ruta no contiene un id_ruta UUID válido.");return;}
        if(logisticsDeliveryRouteField!=null)logisticsDeliveryRouteField.setText(resolvedRoute);
        Object stops=route.get("orden_entrega");
        if(stops instanceof List<?> list&&!list.isEmpty()){
          String code=String.valueOf(list.getFirst());
          if(code.isBlank()||code.length()>18){showError(status,"La ruta no contiene un código de guía válido para distribución.");return;}
          if(logisticsDeliveryCodeField!=null)logisticsDeliveryCodeField.setText(code);
          if(logisticsDeliverySubmitButton!=null)logisticsDeliverySubmitButton.setEnabled(true);
        }else showError(status,"La ruta consultada no contiene paradas para distribuir.");
      },null);
    });
    panel.add(content,BorderLayout.CENTER);return panel;
  }

  private JPanel deliveryLogisticsPanel() {
    JPanel panel=page("Distribución de última milla","Registra y consulta los intentos de entrega asociados a una parada de ruta.");
    JPanel content=new JPanel(new BorderLayout(8,8));content.setOpaque(false);
    JPanel form=formGrid();
    logisticsDeliveryRouteField=field(form,"ID de ruta (UUID)","");
    logisticsDeliveryCodeField=field(form,"Código de guía","");
    logisticsDeliveryRouteField.setEditable(false);logisticsDeliveryCodeField.setEditable(false);
    JComboBox<String> result=combo(form,"Resultado del intento","entregado","no entregado","reprogramado");
    JTextField evidence=new JTextField();JButton selectEvidence=new JButton("Seleccionar imagen...");
    JPanel evidenceInput=new JPanel(new BorderLayout(4,0));evidenceInput.setOpaque(false);
    evidenceInput.add(evidence,BorderLayout.CENTER);evidenceInput.add(selectEvidence,BorderLayout.EAST);
    form.add(labeled("Evidencia (imagen de firma/foto: URL o ruta)",evidenceInput));
    JTextField dateTime=field(form,"Fecha y hora ISO 8601",Instant.now().toString());
    JTextField latitude=field(form,"Latitud (opcional)",""),longitude=field(form,"Longitud (opcional)","");
    JTextField attemptId=new JTextField(32);JButton submit=new JButton("Registrar intento (POST)"),consult=new JButton("Consultar intento (GET)");
    attemptId.setEditable(false);submit.setEnabled(false);consult.setEnabled(false);logisticsDeliverySubmitButton=submit;
    JPanel controls=new JPanel(new FlowLayout(FlowLayout.LEFT));controls.setOpaque(false);
    controls.add(submit);controls.add(new JLabel("id_intento:"));controls.add(attemptId);controls.add(consult);
    JTextArea output=logisticsOutput();JLabel status=new JLabel("La evidencia es obligatoria cuando el resultado es entregado.");
    JPanel requestPanel=new JPanel(new BorderLayout(6,6));requestPanel.setOpaque(false);requestPanel.add(form,BorderLayout.NORTH);requestPanel.add(controls,BorderLayout.CENTER);
    content.add(requestPanel,BorderLayout.NORTH);content.add(new JScrollPane(output),BorderLayout.CENTER);content.add(status,BorderLayout.SOUTH);
    selectEvidence.addActionListener(e->{
      JFileChooser chooser=new JFileChooser();chooser.setDialogTitle("Seleccionar evidencia de entrega");
      chooser.setFileFilter(new FileNameExtensionFilter("Imágenes (PNG, JPG, GIF, WEBP, BMP, TIFF)","png","jpg","jpeg","gif","webp","bmp","tif","tiff"));
      if(chooser.showOpenDialog(frame)==JFileChooser.APPROVE_OPTION)evidence.setText(chooser.getSelectedFile().getAbsolutePath());
    });
    submit.addActionListener(e->{
      String route=logisticsDeliveryRouteField.getText().trim(),code=logisticsDeliveryCodeField.getText().trim();
      String outcome=String.valueOf(result.getSelectedItem()),evidenceValue=evidence.getText().trim();
      if(!isCanonicalUuid(route)){showError(status,"HTTP 400: id_ruta debe ser un UUID válido.");return;}
      if(code.isBlank()||code.length()>18){showError(status,"HTTP 400: codigo_guia es obligatorio (máximo 18 caracteres).");return;}
      if(evidenceValue.length()>2048){showError(status,"HTTP 400: evidencia no puede superar 2048 caracteres.");return;}
      if("entregado".equals(outcome)&&evidenceValue.isBlank()){showError(status,"HTTP 422: Falta la evidencia en una entrega.");return;}
      if(!evidenceValue.isBlank()&&!isImageEvidenceReference(evidenceValue)){showError(status,"HTTP 400: evidencia debe ser una URL o ruta a una imagen de firma/foto (PNG, JPG, GIF, WEBP, BMP o TIFF).");return;}
      Instant capturedAt;
      try{capturedAt=OffsetDateTime.parse(dateTime.getText().trim()).toInstant();}
      catch(Exception ex){showError(status,"HTTP 400: fecha_hora debe ser ISO 8601.");return;}
      Map<String,Object> geo=null;
      if(!latitude.getText().isBlank()||!longitude.getText().isBlank()){
        try{
          java.math.BigDecimal lat=new java.math.BigDecimal(latitude.getText().trim().replace(',','.'));
          java.math.BigDecimal lon=new java.math.BigDecimal(longitude.getText().trim().replace(',','.'));
          if(lat.compareTo(new java.math.BigDecimal("-90"))<0||lat.compareTo(new java.math.BigDecimal("90"))>0
              ||lon.compareTo(new java.math.BigDecimal("-180"))<0||lon.compareTo(new java.math.BigDecimal("180"))>0
              ||lat.scale()>6||lon.scale()>6)
            throw new NumberFormatException();
          geo=map("latitud",lat,"longitud",lon);
        }catch(NumberFormatException ex){showError(status,"HTTP 400: geolocalizacion requiere latitud y longitud dentro de sus rangos y hasta 6 decimales.");return;}
      }
      Map<String,Object> payload=map("id_ruta",route,"codigo_guia",code,"resultado_intento",outcome,
          "evidencia",evidenceValue.isBlank()?null:evidenceValue,"fecha_hora",capturedAt.toString(),"geolocalizacion",geo);
      submit.setEnabled(false);
      callLogistics("POST","/entregas",payload,output,status,response->{
        attemptId.setText(val(asMap(response),"id_intento"));submit.setEnabled(true);consult.setEnabled(!attemptId.getText().isBlank());
      },error->submit.setEnabled(true));
    });
    consult.addActionListener(e->{
      String id=attemptId.getText().trim();if(!isCanonicalUuid(id)){showError(status,"HTTP 400: id_intento debe ser un UUID válido.");return;}
      callLogistics("GET","/entregas/"+enc(id),null,output,status,null,null);
    });
    panel.add(content,BorderLayout.CENTER);return panel;
  }

  private JPanel trackingLogisticsPanel() {
    JPanel panel=page("Trazabilidad","Actualiza el estado del envío y consulta su historial auditado.");
    JPanel content=new JPanel(new BorderLayout(8,8));content.setOpaque(false);
    JPanel form=formGrid();
    JTextField code=field(form,"Código de guía",""),dateTime=field(form,"Fecha y hora ISO 8601",Instant.now().toString());
    JComboBox<String> state=combo(form,"Nuevo estado","registrado","clasificado","en ruta","entregado","no entregado");
    JTextField location=field(form,"Ubicación (opcional)",""),responsible=field(form,"ID del responsable","");
    JButton update=new JButton("Registrar estado (POST)"),refresh=new JButton("Consultar historial (GET)");
    JPanel controls=new JPanel(new FlowLayout(FlowLayout.LEFT));controls.setOpaque(false);controls.add(update);controls.add(refresh);
    DefaultTableModel history=model("Estado","Fecha y hora","Ubicación","Responsable");JTable historyTable=table(history);
    JTextArea output=logisticsOutput();JLabel statusLabel=new JLabel("Solo se aceptan transiciones válidas: registrado → clasificado → en ruta → entregado/no entregado.");
    JPanel top=new JPanel(new BorderLayout(6,6));top.setOpaque(false);top.add(form,BorderLayout.NORTH);top.add(controls,BorderLayout.SOUTH);
    JPanel lower=new JPanel(new GridLayout(1,2,8,8));lower.setOpaque(false);
    lower.add(wrap("Respuesta",new JScrollPane(output)));lower.add(wrap("Historial",new JScrollPane(historyTable)));
    content.add(top,BorderLayout.NORTH);content.add(lower,BorderLayout.CENTER);content.add(statusLabel,BorderLayout.SOUTH);
    Runnable loadHistory=()->{
      String guide=code.getText().trim();if(guide.isBlank()){showError(statusLabel,"HTTP 400: codigo_guia es obligatorio.");return;}
      callLogistics("GET","/envios/"+enc(guide)+"/estados",null,output,statusLabel,response->{
        List<Map<String,Object>> entries=asList(response);history.setRowCount(0);
        for(Map<String,Object> entry:entries)history.addRow(new Object[]{val(entry,"nuevo_estado"),val(entry,"fecha_hora"),val(entry,"ubicacion"),val(entry,"id_responsable")});
        statusLabel.setText("Historial consultado: "+entries.size()+" estados.");
      },null);
    };
    update.addActionListener(e->{
      String guide=code.getText().trim(),actor=responsible.getText().trim();if(guide.isBlank()||guide.length()>18){showError(statusLabel,"HTTP 400: codigo_guia es obligatorio (máximo 18 caracteres).");return;}
      if(actor.isBlank()||actor.length()>100){showError(statusLabel,"HTTP 400: id_responsable es obligatorio (máximo 100 caracteres).");return;}
      if(location.getText().trim().length()>250){showError(statusLabel,"HTTP 400: ubicacion no puede superar 250 caracteres.");return;}
      Instant capturedAt;try{capturedAt=OffsetDateTime.parse(dateTime.getText().trim()).toInstant();}
      catch(Exception ex){showError(statusLabel,"HTTP 400: fecha_hora debe ser ISO 8601.");return;}
      Map<String,Object> payload=map("nuevo_estado",state.getSelectedItem(),"fecha_hora",capturedAt.toString(),
          "ubicacion",location.getText().trim().isBlank()?null:location.getText().trim(),"id_responsable",actor);
      callLogistics("POST","/envios/"+enc(guide)+"/estados",payload,output,statusLabel,response->loadHistory.run(),null);
    });
    refresh.addActionListener(e->loadHistory.run());
    panel.add(content,BorderLayout.CENTER);return panel;
  }

  private void callLogistics(String method,String path,Object payload,JTextArea output,JLabel status,
                             Consumer<Object> onSuccess,Consumer<String> onError) {
    status.setText(method+" "+path+"…");
    runAsync(()->{
      Object response=request(method,path,payload);
      SwingUtilities.invokeLater(()->{
        if(output!=null)output.setText(response==null?"(sin contenido)":prettyJson(response));
        status.setText(method+" "+path+" completado.");
        if(onSuccess!=null)onSuccess.accept(response);
      });
    },error->{
      status.setText(error);
      if(onError!=null)onError.accept(error);
    });
  }

  private void pollLogisticsOperation(JTextField requestId,JTextArea output,JLabel status,
                                      Consumer<Map<String,Object>> onCompleted) {
    String id=requestId.getText().trim();
    if(!isCanonicalUuid(id)){showError(status,"HTTP 400: id_solicitud debe ser un UUID válido.");return;}
    callLogistics("GET","/solicitudes/"+enc(id),null,output,status,response->{
      Map<String,Object> operation=asMap(response);String state=val(operation,"estado");
      if("completada".equalsIgnoreCase(state)){
        status.setText("Solicitud completada.");
        if(onCompleted!=null&&operation.get("resultado") instanceof Map<?,?>)
          onCompleted.accept(asMap(operation.get("resultado")));
      }else if("fallida".equalsIgnoreCase(state)){
        showError(status,"HTTP "+val(operation,"codigo_error")+": "+val(operation,"mensaje_error"));
        if(logisticsRouteAssignButton!=null&&isCanonicalUuid(logisticsRouteLotField.getText()))
          logisticsRouteAssignButton.setEnabled(true);
      }else status.setText("Solicitud aún en proceso: "+state+". Vuelve a consultar en unos segundos.");
    },null);
  }

  private JTextArea logisticsOutput() {
    JTextArea output=new JTextArea(7,70);output.setEditable(false);output.setLineWrap(true);
    output.setWrapStyleWord(true);output.setFont(new Font(Font.MONOSPACED,Font.PLAIN,12));return output;
  }

  private static JPanel wrap(String title,JComponent component) {
    JPanel panel=new JPanel(new BorderLayout(4,4));panel.setOpaque(false);
    panel.setBorder(BorderFactory.createTitledBorder(title));panel.add(component,BorderLayout.CENTER);return panel;
  }

  private static boolean isImageEvidenceReference(String value) {
    String reference=value.trim();
    if(reference.isEmpty()||reference.chars().anyMatch(Character::isISOControl))return false;
    String path=reference;
    if(reference.matches("(?i)^https?://.*")){
      try{path=URI.create(reference).getPath();}catch(IllegalArgumentException ex){return false;}
    }else if(reference.contains("://"))return false;
    if(path==null||path.isBlank())return false;
    int query=path.indexOf('?');if(query>=0)path=path.substring(0,query);
    int fragment=path.indexOf('#');if(fragment>=0)path=path.substring(0,fragment);
    return path.matches("(?i).*\\.(png|jpe?g|gif|webp|bmp|tiff?)$");
  }

  private JPanel adminPanel(){
    JPanel p=page("Administración de Operaciones y Reglas", "Endpoints disponibles, simulación local de reglas y operaciones del backend.");
    JPanel shell=new JPanel(new BorderLayout(8,8));shell.setOpaque(false);JPanel banner=new JPanel(new BorderLayout());banner.setOpaque(false);banner.add(new JLabel("PANEL DE ADMINISTRACIÓN · ENDPOINTS, REGLAS Y CONTROL CRUD"),BorderLayout.WEST);JLabel permissions=new JLabel("GET · POST · PUT   |   DELETE protegido");permissions.setForeground(new Color(30,110,80));banner.add(permissions,BorderLayout.EAST);
    JTabbedPane sections=new JTabbedPane();sections.addTab("Reglas y Tarifario",ruleSimulationPanel());sections.addTab("Consola Endpoints",endpointConsolePanel());sections.addTab("Gestión POST / PUT / GET",crudConsolePanel());sections.addTab("Zona Peligrosa (DELETE)",deletePanel());shell.add(banner,BorderLayout.NORTH);shell.add(sections,BorderLayout.CENTER);p.add(shell,BorderLayout.CENTER);return p;
  }

  private JPanel ruleSimulationPanel(){
    JPanel p=new JPanel(new BorderLayout(8,8));p.setOpaque(false);JPanel form=formGrid();JTextField kg=field(form,"Peso del envío (kg)","2.5"),max=field(form,"Límite máximo (kg)","10");JComboBox<String> line=combo(form,"Línea de negocio","Personal (x1.00)","Empresarial (x1.10)","Encomienda (x1.20)","Filatelia (x0.90)");JTextField base=field(form,"Tarifa base (S/)","10"),perKg=field(form,"Costo por kg (S/)","3.5"),tax=field(form,"IGV (%)","18"),blocked=field(form,"Palabras prohibidas (separadas por coma)","explosivo, inflamable, arma, narcótico"),sample=field(form,"Contenido de prueba","Documentos y libros");
    JPanel box=new JPanel(new BorderLayout(8,10));box.setBackground(Color.WHITE);box.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createTitledBorder("Reglas postales y simulación"),new EmptyBorder(8,10,8,10)));
    JPanel formHolder=new JPanel(new BorderLayout());formHolder.setOpaque(false);formHolder.add(form,BorderLayout.NORTH);box.add(formHolder,BorderLayout.NORTH);
    JPanel results=new JPanel(new FlowLayout(FlowLayout.LEFT,18,9));results.setOpaque(false);results.setBorder(BorderFactory.createTitledBorder("Resultado de la evaluación"));JLabel weightState=new JLabel("Peso pendiente"),contentState=new JLabel("Contenido pendiente"),dispatch=new JLabel("Pendiente"),subtotal=new JLabel("Subtotal: -"),total=new JLabel("Total c/IGV: -");for(JLabel label:List.of(weightState,contentState,dispatch,subtotal,total))results.add(label);box.add(results,BorderLayout.CENTER);
    JButton evaluate=new JButton("Evaluar reglas");evaluate.setPreferredSize(new Dimension(180,34));JPanel actions=new JPanel(new FlowLayout(FlowLayout.RIGHT,0,0));actions.setOpaque(false);actions.add(evaluate);p.add(box,BorderLayout.NORTH);p.add(actions,BorderLayout.SOUTH);
    Runnable calc=()->{try{double w=Double.parseDouble(kg.getText().replace(',','.')),limit=Double.parseDouble(max.getText().replace(',','.')),b=Double.parseDouble(base.getText().replace(',','.')),rate=Double.parseDouble(perKg.getText().replace(',','.')),percent=Double.parseDouble(tax.getText().replace(',','.'));if(w<=0||limit<=0||b<0||rate<0||percent<0)throw new IllegalArgumentException("Revisa los valores: peso y límite deben ser positivos.");boolean validWeight=w<=limit;weightState.setText(validWeight?"Dentro del límite":"Supera el límite");weightState.setForeground(validWeight?new Color(30,110,80):Color.RED);String text=sample.getText().toLowerCase(Locale.ROOT);boolean validContent=true;for(String term:blocked.getText().split(",")){String word=term.trim().toLowerCase(Locale.ROOT);if(!word.isEmpty()&&text.contains(word)){validContent=false;break;}}contentState.setText(validContent?"Contenido permitido":"Contenido restringido");contentState.setForeground(validContent?new Color(30,110,80):Color.RED);String chosen=String.valueOf(line.getSelectedItem());double multiplier=chosen.startsWith("Empresarial")?1.10:chosen.startsWith("Encomienda")?1.20:chosen.startsWith("Filatelia")?.90:1.0;double sub=Math.round((b+w*rate)*multiplier*100)/100.0,all=Math.round(sub*(1+percent/100)*100)/100.0;subtotal.setText("Subtotal ("+chosen.split(" ")[0]+"): S/ "+String.format(Locale.US,"%.2f",sub));total.setText("Total c/IGV: S/ "+String.format(Locale.US,"%.2f",all));dispatch.setText(validWeight&&validContent?"APTO PARA DESPACHO":"NO APTO");dispatch.setForeground(validWeight&&validContent?new Color(30,110,80):Color.RED);}catch(Exception ex){message("No se pudo evaluar: "+ex.getMessage());}};
    evaluate.addActionListener(e->calc.run());calc.run();return p;
  }

  private JPanel endpointConsolePanel(){
    JPanel p=new JPanel(new BorderLayout(8,8));p.setOpaque(false);JPanel box=new JPanel(new BorderLayout(6,8));box.setBackground(Color.WHITE);box.setBorder(BorderFactory.createTitledBorder("Accesos rápidos y consola HTTP manual"));JPanel quick=new JPanel(new FlowLayout(FlowLayout.LEFT,6,5));quick.setOpaque(false);JComboBox<String> method=new JComboBox<>(new String[]{"GET","POST","PUT","DELETE"});JTextField path=new JTextField("/clientes",26);JTextArea body=new JTextArea(5,70);body.setText("");JTextArea output=new JTextArea();output.setEditable(false);output.setFont(new Font(Font.MONOSPACED,Font.PLAIN,13));JLabel status=new JLabel("Selecciona una ruta o escribe una solicitud HTTP.");
    for(String[] endpoint:new String[][]{{"GET /clientes","GET","/clientes"},{"GET /envios","GET","/envios"},{"POST /clientes","POST","/clientes"},{"POST /envios","POST","/envios"},{"PUT /clientes/{id}","PUT","/clientes/"}}){JButton button=new JButton(endpoint[0]);button.addActionListener(e->{method.setSelectedItem(endpoint[1]);path.setText(endpoint[2]);});quick.add(button);}JPanel requestLine=new JPanel(new FlowLayout(FlowLayout.LEFT));requestLine.setOpaque(false);requestLine.add(method);requestLine.add(path);JButton send=new JButton("Enviar");requestLine.add(send);JPanel top=new JPanel(new BorderLayout());top.setOpaque(false);top.add(quick,BorderLayout.NORTH);top.add(requestLine,BorderLayout.SOUTH);JPanel payload=new JPanel(new BorderLayout(4,4));payload.setOpaque(false);payload.add(new JLabel("Cuerpo JSON (para POST/PUT)"),BorderLayout.NORTH);payload.add(new JScrollPane(body),BorderLayout.CENTER);box.add(top,BorderLayout.NORTH);box.add(payload,BorderLayout.CENTER);box.add(status,BorderLayout.SOUTH);JPanel resultPanel=new JPanel(new BorderLayout());resultPanel.setOpaque(false);resultPanel.setBorder(BorderFactory.createTitledBorder("Respuesta del backend"));resultPanel.add(new JScrollPane(output),BorderLayout.CENTER);p.add(box,BorderLayout.NORTH);p.add(resultPanel,BorderLayout.CENTER);
    send.addActionListener(e->runApiRequest(String.valueOf(method.getSelectedItem()),path.getText(),body.getText(),output,status,"Consola manual"));return p;
  }

  private JPanel crudConsolePanel(){
    JPanel p=new JPanel(new BorderLayout(8,8));p.setOpaque(false);JPanel top=new JPanel(new GridLayout(0,2,8,8));top.setOpaque(false);JComboBox<String> method=new JComboBox<>(new String[]{"GET","POST","PUT"});JTextField path=new JTextField("/clientes");top.add(labeled("Método",method));top.add(labeled("Endpoint",path));JTextArea body=new JTextArea(10,60);body.setFont(new Font(Font.MONOSPACED,Font.PLAIN,13));JTextArea output=new JTextArea();output.setEditable(false);output.setFont(new Font(Font.MONOSPACED,Font.PLAIN,13));JLabel status=new JLabel("Usa los nombres de campos definidos por el backend.");JButton run=new JButton("Ejecutar solicitud");JPanel actions=new JPanel(new FlowLayout(FlowLayout.LEFT));actions.setOpaque(false);actions.add(run);actions.add(status);JPanel form=new JPanel(new BorderLayout(6,6));form.setOpaque(false);form.add(top,BorderLayout.NORTH);form.add(new JScrollPane(body),BorderLayout.CENTER);form.add(actions,BorderLayout.SOUTH);JPanel response=new JPanel(new BorderLayout());response.setOpaque(false);response.setBorder(BorderFactory.createTitledBorder("Respuesta JSON"));response.add(new JScrollPane(output),BorderLayout.CENTER);p.add(form,BorderLayout.NORTH);p.add(response,BorderLayout.CENTER);run.addActionListener(e->runApiRequest(String.valueOf(method.getSelectedItem()),path.getText(),body.getText(),output,status,"Gestión CRUD"));return p;
  }

  private JPanel deletePanel(){
    JPanel p=new JPanel(new BorderLayout(8,8));p.setOpaque(false);JPanel box=new JPanel(new BorderLayout(6,8));box.setBackground(new Color(255,250,250));box.setBorder(BorderFactory.createTitledBorder("Zona protegida de administración — eliminación (DELETE)"));JLabel warning=new JLabel("La eliminación es definitiva. El endpoint actual permite eliminar clientes.");warning.setForeground(new Color(150,55,55));JCheckBox enabled=new JCheckBox("Entiendo el impacto y deseo habilitar operaciones DELETE");JComboBox<String> resource=new JComboBox<>(new String[]{"Clientes (/clientes/{id})","Envíos (/envios/{id})"});JTextField id=new JTextField(),confirmation=new JTextField();JLabel confirmLabel=new JLabel("Escribe ELIMINAR para confirmar");JButton delete=new JButton("Ejecutar DELETE definitivo");JLabel status=new JLabel(" ");JTextArea output=new JTextArea();output.setEditable(false);JPanel form=new JPanel(new GridLayout(0,2,8,8));form.setOpaque(false);form.add(labeled("Recurso a eliminar",resource));form.add(labeled("ID del registro",id));form.add(labeled("Confirmación escrita",confirmation));form.add(delete);box.add(warning,BorderLayout.NORTH);JPanel center=new JPanel(new BorderLayout(6,6));center.setOpaque(false);center.add(enabled,BorderLayout.NORTH);center.add(form,BorderLayout.CENTER);center.add(status,BorderLayout.SOUTH);box.add(center,BorderLayout.CENTER);JPanel result=new JPanel(new BorderLayout());result.setOpaque(false);result.setBorder(BorderFactory.createTitledBorder("Respuesta DELETE"));result.add(new JScrollPane(output),BorderLayout.CENTER);p.add(box,BorderLayout.NORTH);p.add(result,BorderLayout.CENTER);delete.setEnabled(false);enabled.addActionListener(e->delete.setEnabled(enabled.isSelected()&&resource.getSelectedIndex()==0));resource.addActionListener(e->{boolean clients=resource.getSelectedIndex()==0;delete.setEnabled(enabled.isSelected()&&clients);warning.setText(clients?"La eliminación es definitiva. El backend local admite DELETE /clientes/{id}.":"El backend actual todavía no implementa DELETE /envios/{id}.");});delete.addActionListener(e->{if(!enabled.isSelected()||resource.getSelectedIndex()!=0||confirmation.getText().trim().equals("ELIMINAR")==false||id.getText().isBlank()){showError(status,"Activa la confirmación, ingresa un ID y escribe ELIMINAR.");return;}runApiRequest("DELETE","/clientes/"+enc(id.getText().trim()),"",output,status,"DELETE de cliente");});return p;
  }

  private JPanel backendTestsPanel(){
    JPanel p=page("Pruebas del backend", "Comprobaciones de lectura contra el servicio configurado en "+baseUrl+".");JPanel actions=new JPanel(new FlowLayout(FlowLayout.LEFT));actions.setOpaque(false);JButton clients=new JButton("Probar GET /clientes"),shipments=new JButton("Probar GET /envios");actions.add(clients);actions.add(shipments);JTextArea result=new JTextArea();result.setEditable(false);result.setFont(new Font(Font.MONOSPACED,Font.PLAIN,13));JLabel status=new JLabel("Las comprobaciones usan solicitudes GET y no modifican datos.");p.add(actions,BorderLayout.NORTH);p.add(new JScrollPane(result),BorderLayout.CENTER);p.add(status,BorderLayout.SOUTH);clients.addActionListener(e->runApiRequest("GET","/clientes","",result,status,"Prueba de lectura"));shipments.addActionListener(e->runApiRequest("GET","/envios","",result,status,"Prueba de lectura"));return p;
  }

  private void runApiRequest(String method,String path,String body,JTextArea output,JLabel status,String source){String route=path.trim();if(!route.startsWith("/")){showError(status,"El endpoint debe comenzar con /.");return;}Object payload=null;try{if(body!=null&&!body.isBlank())payload=JSON.readValue(body,Object.class);}catch(Exception ex){showError(status,"JSON inválido: "+ex.getMessage());return;}Object requestBody=payload;runAsync(()->{Object result=request(method,route,requestBody);String formatted=result==null?"(sin contenido)":prettyJson(result);SwingUtilities.invokeLater(()->{output.setText(formatted);status.setText(method+" "+route+" completado correctamente. · "+source);});},error->{output.setText(error);status.setText(method+" "+route+" falló: "+error);});}
  private static String prettyJson(Object value){try{return JSON.writerWithDefaultPrettyPrinter().writeValueAsString(value);}catch(Exception ex){return String.valueOf(value);}}

  private JPanel architecturePanel(){JPanel p=page("Arquitectura cliente-servidor", "Diseño para presentación en máquinas físicas, conectadas a la misma red.");JTextArea info=new JTextArea("CLIENTE — Java Swing\nEsta aplicación se ejecuta en la máquina del usuario.\n\nSERVIDOR DE SERVICIOS — backend existente\nConfigure aquí la dirección IP y puerto del backend (por ejemplo http://192.168.1.20:8081).\nEl backend valida las operaciones y se conecta a la base de datos compartida.\n\nSERVIDOR DE BASE DE DATOS — instancia existente\nLa base de datos sigue siendo la que utiliza el backend. El cliente de escritorio no abre conexiones directas a ella.\n\nFlujo: Java Swing → HTTP → servicio backend → base de datos\n\nLa aplicación no requiere navegador ni máquina virtual. Se ejecuta con Java instalado en cada equipo.");info.setEditable(false);info.setFont(new Font(Font.SANS_SERIF,Font.PLAIN,16));info.setBorder(new EmptyBorder(20,20,20,20));p.add(info,BorderLayout.CENTER);return p;}

  private void configure(){JTextField url=new JTextField(baseUrl,32);JPanel form=new JPanel(new GridLayout(0,1,5,5));form.add(new JLabel("URL base del servicio backend"));form.add(url);if(JOptionPane.showConfirmDialog(frame,form,"Conexión del cliente",JOptionPane.OK_CANCEL_OPTION)==JOptionPane.OK_OPTION){baseUrl=url.getText().trim().replaceAll("/+$","");SETTINGS.put("backend.url",baseUrl);refreshConnection();}}
  private void refreshConnection(){connection.setText("Servicio: "+baseUrl);}
  private static String httpErrorMessage(int status,String path){
    boolean clients=path.startsWith("/clientes");
    boolean shipments=path.startsWith("/envios");
    boolean tariffs=path.startsWith("/tarifas");
    boolean payments=path.startsWith("/cobros");
    boolean guides=path.startsWith("/guias");
    boolean classifications=path.startsWith("/clasificaciones");
    boolean routes=path.startsWith("/rutas");
    boolean deliveries=path.startsWith("/entregas");
    boolean tracking=path.matches("/envios/[^/]+/estados");
    boolean operations=path.startsWith("/solicitudes");
    String detail=switch(status){
      case 400 -> tariffs?"Datos inválidos (peso no positivo o campo faltante)":tracking||classifications||routes||deliveries?"Datos inválidos (revisa los campos obligatorios y sus formatos)":shipments?"Datos inválidos (peso no positivo o línea de negocio inexistente)":guides?"Datos inválidos (UUID de envío o cobro)": "Datos inválidos";
      case 401 -> "No autenticado";
      case 404 -> classifications?"Guía o centro de clasificación no encontrado":routes?"Lote o ruta no encontrado":deliveries?"Ruta o guía no encontrada":tracking?"Guía no encontrada":operations?"Solicitud logística no encontrada":tariffs?"Sin tarifa definida para esa línea, origen y destino":shipments?"Envío no encontrado (en consultas)":clients?"Cliente no encontrado":payments?"Cobro no encontrado (en consultas)":guides?(path.equals("/guias")?"Envío o cobro no encontrado":"Guía no encontrada"):"Recurso no encontrado";
      case 409 -> classifications?"El envío ya fue clasificado":routes?"El lote ya tiene ruta asignada":deliveries?"Intento ya registrado":tracking?"Transición de estado no válida":clients?"Cliente duplicado":payments?"Cobro duplicado (mismo envío y referencia de operación)":guides?"Ya existe una guía para este envío":"Conflicto en la solicitud";
      case 422 -> classifications?"Destino no reconocido":routes?"Sin transporte disponible para esa zona y fecha":deliveries?"Falta la evidencia en una entrega":tracking?"Transición de estado no válida":shipments?"Contenido no permitido para el transporte postal":payments?"Pago rechazado por la pasarela o el banco":guides?"El pago no está aprobado o no corresponde al envío":"Solicitud no procesable";
      case 503 -> "Servicio no disponible";
      default -> "Error del servicio.";
    };
    return "HTTP "+status+": "+detail;
  }
  private Object request(String method,String path,Object body){
    try{
      String url=baseUrl.replaceAll("/+$","")+path;
      HttpClient client=HttpClient.newHttpClient();
      HttpResponse<String> response=send(client,method,url,body);
      if(response.statusCode()==403)throw new IllegalStateException("HTTP 403: el backend no permite esta operación.");
      if(response.statusCode()<200||response.statusCode()>=300)throw new IllegalStateException(httpErrorMessage(response.statusCode(),path,response.body()));
      if(response.body().isBlank())return null;
      try{return JSON.readValue(response.body(),Object.class);}catch(Exception ignored){return response.body();}
    }catch(java.net.ConnectException|java.net.http.HttpTimeoutException|java.nio.channels.UnresolvedAddressException e){throw new IllegalStateException("HTTP 503: Servicio no disponible",e);}catch(Exception e){throw new IllegalStateException(e.getMessage(),e);}
  }
  private static String httpErrorMessage(int status,String path,String body){
    String fallback=httpErrorMessage(status,path);
    if(body==null||body.isBlank())return fallback;
    try{
      Object parsed=JSON.readValue(body,Object.class);
      if(parsed instanceof Map<?,?> raw){
        @SuppressWarnings("unchecked") Map<String,Object> error=(Map<String,Object>)raw;
        String message=val(error,"mensaje");
        if(message.isBlank())message=val(error,"detail");
        if(!message.isBlank()){
          Object fields=error.get("campos");
          return "HTTP "+status+": "+message+(fields instanceof Map<?,?> map&&!map.isEmpty()?" · "+prettyJson(fields):"");
        }
      }
    }catch(Exception ignored){ }
    return fallback;
  }
  private HttpResponse<String> send(HttpClient client,String method,String url,Object body)throws Exception{
    HttpRequest.Builder builder=HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(20)).header("Accept","application/json");
    if(body==null)builder.method(method,HttpRequest.BodyPublishers.noBody());
    else builder.header("Content-Type","application/json; charset=utf-8").method(method,HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body),StandardCharsets.UTF_8));
    return client.send(builder.build(),HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
  }
  private void runAsync(Runnable task){runAsync(task,error->{});}
  private void runAsync(Runnable task,Consumer<String> onError){new SwingWorker<Void,Void>(){protected Void doInBackground(){task.run();return null;}protected void done(){try{get();}catch(Exception e){String error=rootMessage(e);handlingAsyncError=true;try{onError.accept(error);}finally{handlingAsyncError=false;}message(error);}}}.execute();}
  private static String rootMessage(Exception e){Throwable c=e;while(c.getCause()!=null)c=c.getCause();return c.getMessage()==null?"Error de conexión":c.getMessage();}
  private void message(String text){
    if(!SwingUtilities.isEventDispatchThread()){SwingUtilities.invokeLater(()->message(text));return;}
    if(handlingAsyncError)return;
    long now=System.nanoTime();
    if(errorDialogVisible||text.equals(lastErrorMessage)&&now-lastErrorMessageAt<1_500_000_000L)return;
    errorDialogVisible=true;lastErrorMessage=text;lastErrorMessageAt=now;
    try{JOptionPane.showMessageDialog(frame,text,"SERPOST",JOptionPane.ERROR_MESSAGE);}
    finally{errorDialogVisible=false;}
  }
  private boolean confirm(String text){return JOptionPane.showConfirmDialog(frame,text,"Confirmar",JOptionPane.YES_NO_OPTION)==JOptionPane.YES_OPTION;}
  @SuppressWarnings("unchecked") private static List<Map<String,Object>> asList(Object o){if(o instanceof List<?> l)return (List<Map<String,Object>>)l;return List.of();}
  private static Map<String,Object> map(Object... kv){Map<String,Object>m=new LinkedHashMap<>();for(int i=0;i<kv.length;i+=2)m.put((String)kv[i],kv[i+1]);return m;}
  private static String val(Map<String,Object>m,String k){Object v=m.get(k);return v==null?"":String.valueOf(v);}
  private static String shortId(Map<String,Object>m){String id=idOf(m);return id.length()>10?id.substring(0,8)+"…":id;}
  private static String idOf(Map<String,Object>m){String id=val(m,"id");if(id.isBlank())id=val(m,"id_cliente");if(id.isBlank())id=val(m,"id_envio");return id;}
  private static String enc(String s){return java.net.URLEncoder.encode(s,StandardCharsets.UTF_8);}
  private static double parseWeight(String s){return Double.parseDouble(s.trim().replace(',','.'));}
  private static Map<String,Object> selected(JTable t,List<Map<String,Object>> rows){int r=t.getSelectedRow();return r<0?null:rows.get(t.convertRowIndexToModel(r));}
}
